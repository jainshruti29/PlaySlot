# PS-043 — Nearby venue discovery

The [OpenAPI specification](openapi.yaml) describes the implemented discovery endpoints, and the [venue lifecycle](venue.md) defines publication eligibility. This design also describes the planned expanded search endpoint.

## Internal query implementation

PS-046 adds an internal location provider for forward and reverse geocoding and map marker links. The default local mock resolves Bengaluru and Mumbai without network calls. To enable Mapbox Geocoding v6, set `PLAYSLOT_LOCATION_PROVIDER=mapbox` and supply `PLAYSLOT_MAPBOX_TOKEN` through the backend secret environment. `PLAYSLOT_LOCATION_TIMEOUT_MS` defaults to 2000 and accepts 1–10,000 for Mapbox. Lookups return an empty result when there is no match and distinguish invalid locations, quota exhaustion, timeouts, and provider failures. Calls are single-attempt and temporary geocodes are ephemeral. Map marker links point to OpenStreetMap and contain the selected coordinates. [Mapbox Geocoding API](https://docs.mapbox.com/api/search/geocoding/)

PS-044 and PS-045 provide the internal `NearbyVenues` query. It supports radius, sport, physical resource type (`COURT` or `TURF`), all-of active amenities, and inclusive indicative-price bounds. Sport, resource type, and the minimum price must come from the same eligible court and sport. A single SQL statement applies the filters before returning a distance- or price-ordered keyset page.

Flyway V14 creates `search.indicative_offers` for public base prices in paise for 60-minute sessions. The query reads offers within seven days of the first-page anchor and checks freshness at each page read. A venue with no qualifying price remains discoverable without price bounds and sorts last in either price direction. Populating this projection from Pricing and exposing the public API are follow-up work.

## Search API

The customer home page uses the anonymous discovery endpoints below. These provide the first 20 nearest eligible venues while the broader search API described in this design remains planned.

| Endpoint | Behavior |
|---|---|
| `GET /api/v1/discovery/sports` | Lists IDs and names for enabled sports. |
| `GET /api/v1/discovery/venues` | Accepts required `latitude` and `longitude`, optional `radiusMeters` (default 10,000), and optional `sportId`. Returns `items` with venue IDs, names, public coordinates, distances, and nullable indicative prices, plus `hasMore` when a narrower search may help. Responses use `Cache-Control: no-store`. |
| `GET /api/v1/venues/{venueId}` | Returns approved, published venue details, ready photos, active amenities and eligible courts with enabled sport names. Indicative price is the lowest fresh one-hour offer across eligible courts in the next seven days, or null when pricing is unavailable. |

The discovery map and list share the same ordered venue results. The map uses Leaflet and defaults to OpenStreetMap raster imagery with attribution. Set `VITE_MAP_TILE_URL` and `VITE_MAP_TILE_ATTRIBUTION` together when deploying with a different tile provider. Tiles are requested by the browser when the results map opens. The list and markers remain usable if tile imagery is unavailable. [OpenStreetMap tile policy](https://operations.osmfoundation.org/policies/tiles/)

Customers can select one of the home page's supported city centers and search without enabling browser geolocation. The browser requests device coordinates only when the customer chooses **Use my location**. The venue partner overview is at `/workspace`.

### Planned expanded search

The proposed `GET /api/v1/search/venues` would be anonymous and return at most one item per venue. The server would apply visibility and every supplied filter before sorting and pagination.

| Parameter | Semantics |
|---|---|
| `latitude`, `longitude` | Required finite WGS84 decimal degrees. Latitude is in [-90, 90], longitude in [-180, 180]. PostGIS point construction uses longitude first. Normalize negative zero and map +180 to -180 for query identity while retaining distance precision. |
| `radiusMeters` | Inclusive geodesic radius from 1 to 50,000 meters. Default 10,000. |
| `sportId` | Optional UUID. Match at least one active physical court with an enabled association to that enabled sport. Without a sport, require an active court with at least one enabled sport. A well-formed unknown or disabled sport returns an empty page. |
| `minPricePaise`, `maxPricePaise` | Inclusive exact integer INR bounds, each 0 to 9,007,199,254,740,991. Compare with the lowest qualifying 60-minute indicative offer at the venue. A range excludes venues with no known price. A lower bound above the upper bound returns `422 INVALID_FILTER_RANGE`. |
| `amenity` | Repeat for each required active amenity code. All distinct requested codes must match the venue. Accept at most 20 occurrences, with canonical uppercase codes matching the catalog grammar. Deduplicate and sort values for query identity. If any well-formed code is unknown or inactive, return an empty page. |
| `availableFrom`, `availableTo` | Optional paired UTC instants. Search requires a full 60-minute candidate within `[availableFrom, availableTo)` that is shown as available in the projection. Reject reversed or equal windows and windows longer than seven days with `422 INVALID_FILTER_RANGE`. A missing endpoint returns `400 VALIDATION_ERROR`. |
| `sort` | `DISTANCE_ASC` (default), `PRICE_ASC`, or `PRICE_DESC`. Unknown prices sort last in either price direction. Equal prices sort by distance, then venue UUID. |
| `limit`, `cursor` | Default 20, maximum 100. Use the opaque continuation cursor with the same normalized query and page size. |

A candidate is a priced or unpriced 60-minute discovery offer from the same court and sport for the entire interval. Price is the public base charge for that selection, including mandatory venue taxes and excluding customer-specific discounts and checkout fees. Without a requested time window, use the lowest known such offer in the next seven days, anchored to the first page's `asOf` time. With a window, compute the minimum only over offers that meet the availability filter. When a sport is given, price and availability must come from that sport on one eligible court. Use the selected offer's availability for a price-bearing result. Break equal-price offer ties by earliest start time, court UUID, then sport UUID.

A discovery-only request can show a venue before its offer projection exists. In that case the price is null and availability is `UNKNOWN`. Unknown price does not match a price filter. Missing, stale, or unknown availability does not match a time window. With no selected priced offer, return `AVAILABLE` for a matching available offer, `UNAVAILABLE` when the projection covers the evaluated window and has no available offer, or `UNKNOWN` when coverage is incomplete. Treat time hints and prices as estimates and recheck inventory and price in the quote and hold flows.

Example use:

```http
GET /api/v1/search/venues?latitude=12.9716&longitude=77.5946&radiusMeters=7500&amenity=PARKING&amenity=LIGHTING&maxPricePaise=150000&sort=PRICE_ASC&limit=20
```

A successful result includes venue ID, display name, rounded distance in meters, optional indicative price, price duration, availability hint, and matched public amenity codes. An empty result is `200` with an empty `items` list and a null cursor. Malformed types, nonfinite coordinates, or syntactically invalid filters return `400 VALIDATION_ERROR`. Bad, expired, or mismatched cursors return `400 INVALID_CURSOR`. A dependency failure that prevents evaluating a requested filter or visibility returns `503`. Keep admin and supplier information, review state, and private media outside this response.

## Visibility and query strategy

1. Construct the origin once as a WGS84 geography point. Start from Catalog's authoritative visibility rows for `APPROVED` and `PUBLISHED` venues. Select candidates with `ST_DWithin(location, origin, radiusMeters, true)` to use the partial GiST index. Compute spheroidal distance for candidates with `ST_Distance(location, origin, true)`. Apply the radius to the unrounded distance and round separately for display. [PostGIS ST_DWithin](https://postgis.net/docs/ST_DWithin.html) · [PostGIS ST_Distance](https://postgis.net/docs/ST_Distance.html)
2. Check active court and sport membership with an existence query against the Catalog read contract. Match amenities by proving there is no requested code without a corresponding active venue association. Apply these checks before joining offers or ranking.
3. Search owns its offer projection, which carries venue, court, sport, UTC selection bounds, nullable price, availability, and source revisions. Ingest Pricing and Availability facts monotonically by source revision. Recheck current court and sport eligibility before accepting an offer. Ignore offers past their freshness watermark. Pricing and Availability are pending, so callers using only location and catalog filters can be supported first. Price sorting and price or time filters require the corresponding projection to be available.
4. Aggregate qualifying offers by venue before applying the price filter. Quantize spheroidal distance to a millimeter integer for the ordering key. For distance order, use `(distanceMm, venueId)`. For price order, use `(priceMissing, sortPrice, distanceMm, venueId)`, where missing is 1, known is 0, and `sortPrice` is the price for ascending order, its negation for descending order, or zero for null. Compare the cursor tuple strictly, read `limit + 1` rows, and return a cursor only if an extra row exists. Use parameterized SQL and select the fixed ordering expression from the validated enum.
5. Use one read snapshot for each page. Redis is optional and may cache candidate IDs and offer facts, but every returned row must satisfy current Catalog visibility. If Redis is unavailable, use the bounded PostgreSQL query. Avoid logging raw coordinates and cursor payloads. Treat precise location in query strings as sensitive at the edge.

| Access path | Index |
|---|---|
| Nearby approved, published venues | Existing `venues_visible_location_idx` GiST on geography with exactly the two visibility predicates. Keep those predicates in the indexed query. |
| Active courts for candidate venue | `courts_venue_idx (venue_id, status, id)`, partial `courts_active_venue_type_idx (venue_id, resource_type, id)`, court-sports PK `(court_id, sport_id)`, and sports PK. Use `court_sports_sport_idx` when the sport filter is selective. |
| Required amenities | Existing venue-amenity PK `(venue_id, amenity_code)`, reverse `venue_amenities_code_idx (amenity_code, venue_id)`, and amenity PK for the active check. |
| Qualifying offers | Proposed Search-owned B-tree `(venue_id, sport_id, starts_at)` and a supporting `(venue_id, starts_at)` for unfiltered sport. Validate range plans and offer fan-out before adding price or availability partial indexes. |

Sort results after exact eligibility and distance checks. The [search performance baseline](search-performance.md) records plans and latency for dense, sparse, combined-filter, and maximum-radius requests.

## Cursor and consistency

Encode a version, expiry, first-page UTC anchor, query fingerprint, and last sort tuple in an opaque integrity-protected cursor. Use a search-specific server-managed signing key. Bind the fingerprint to normalized origin, radius, sport, price bounds, amenities, availability window, sort, and page size. Do not include the origin directly in the cursor. A proposed validity period is 15 minutes. A page's `asOf` is its UTC read time. Changes between pages can move results, so the cursor offers stable ties and forward traversal for unchanged data. It does not provide snapshot pagination.

## Implementation verification

- Exercise exact radius boundaries, rounding, longitude/latitude order, poles and antimeridian points.
- Verify all-of amenities and that inactive venues, courts, sports, and memberships never widen public search visibility. Race withdrawal against an old cache or offer entry.
- Check inclusive price bounds, zero, null prices, missing availability, and same-court/sport/interval matching. Compare each sorting direction and null ordering.
- Verify tie-heavy pages, an empty result, malformed and mismatched cursors, and Redis fallback.
- Capture query plans and latency with realistic candidate density and offer fan-out. API behavior, offer pricing, and performance remain to be verified during implementation.
