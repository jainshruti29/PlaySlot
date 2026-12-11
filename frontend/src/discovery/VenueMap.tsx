import { useEffect, useRef, useState } from 'react';
import { divIcon, latLngBounds, map, marker, tileLayer } from 'leaflet';
import type { Map as LeafletMap, Marker } from 'leaflet';
import type { Venue } from './discoveryApi';
import 'leaflet/dist/leaflet.css';

const defaultTiles = 'https://tile.openstreetmap.org/{z}/{x}/{y}.png';
const tiles = import.meta.env.VITE_MAP_TILE_URL || defaultTiles;

export default function VenueMap({
  venues,
  selectedId,
  onSelect,
}: {
  venues: Venue[];
  selectedId: string | undefined;
  onSelect: (id: string, revealResult?: boolean) => void;
}) {
  const container = useRef<HTMLDivElement>(null);
  const mapInstance = useRef<LeafletMap | null>(null);
  const markers = useRef(new Map<string, Marker>());
  const [tileStatus, setTileStatus] = useState<'loading' | 'ready' | 'unavailable'>('loading');

  useEffect(() => {
    if (!container.current) return;
    const instance = map(container.current, {
      attributionControl: false,
      scrollWheelZoom: false,
    });
    mapInstance.current = instance;
    const layer = tileLayer(tiles, { maxZoom: 19, noWrap: false });
    layer.on('tileload', () => setTileStatus('ready'));
    layer.on('tileerror', () =>
      setTileStatus((status) => (status === 'ready' ? status : 'unavailable')),
    );
    layer.addTo(instance);
    const resize = new ResizeObserver(() => instance.invalidateSize({ pan: false }));
    resize.observe(container.current);
    return () => {
      resize.disconnect();
      instance.remove();
      mapInstance.current = null;
    };
  }, []);

  useEffect(() => {
    const instance = mapInstance.current;
    if (!instance || venues.length === 0) return;
    const active = markers.current;
    const reference = venues[0].longitude;
    const bounds = latLngBounds([]);
    venues.forEach((venue, index) => {
      const longitude =
        reference + ((((venue.longitude - reference + 180) % 360) + 360) % 360) - 180;
      const position: [number, number] = [venue.latitude, longitude];
      bounds.extend(position);
      const pin = marker(position, {
        title: venue.name,
        icon: divIcon({
          className: 'discovery-pin',
          html: String(index + 1),
          iconSize: [34, 34],
          iconAnchor: [17, 17],
        }),
      })
        .on('click', ({ originalEvent }) =>
          onSelect(venue.venueId, !(originalEvent instanceof KeyboardEvent)),
        )
        .addTo(instance);
      active.set(venue.venueId, pin);
    });
    instance.fitBounds(bounds, { padding: [38, 38], maxZoom: 15, animate: false });
    venues.forEach((venue) => {
      const element = active.get(venue.venueId)?.getElement();
      element?.setAttribute('aria-label', venue.name);
      element?.addEventListener('keydown', (event) => {
        if (event.key === ' ') {
          event.preventDefault();
          onSelect(venue.venueId, false);
        }
      });
    });
    return () => {
      active.forEach((pin) => pin.remove());
      active.clear();
    };
  }, [venues, onSelect]);

  useEffect(() => {
    markers.current.forEach((pin, id) => {
      const selected = id === selectedId;
      pin.getElement()?.classList.toggle('discovery-pin-selected', selected);
      pin.getElement()?.setAttribute('aria-pressed', String(selected));
      pin.setZIndexOffset(selected ? 1000 : 0);
      if (selected) mapInstance.current?.panInside(pin.getLatLng(), { padding: [38, 38] });
    });
  }, [venues, onSelect, selectedId]);

  return (
    <section id="discovery-map" className="discovery-map-panel" aria-label="Venue map">
      <div className="discovery-map" ref={container} />
      <footer>
        <span role="status">
          {tileStatus === 'loading' && 'Loading map…'}
          {tileStatus === 'unavailable' &&
            'Map imagery is unavailable. Venue markers and the list are still available.'}
        </span>
        {tiles === defaultTiles ? (
          <a href="https://www.openstreetmap.org/copyright">© OpenStreetMap contributors</a>
        ) : (
          <span>{import.meta.env.VITE_MAP_TILE_ATTRIBUTION}</span>
        )}
      </footer>
    </section>
  );
}
