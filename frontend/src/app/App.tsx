import { useEffect, useState } from 'react';
import ArrowForwardRounded from '@mui/icons-material/ArrowForwardRounded';
import CalendarMonthOutlined from '@mui/icons-material/CalendarMonthOutlined';
import ChevronRightRounded from '@mui/icons-material/ChevronRightRounded';
import GridViewRounded from '@mui/icons-material/GridViewRounded';
import LocationOnOutlined from '@mui/icons-material/LocationOnOutlined';
import MenuRounded from '@mui/icons-material/MenuRounded';
import ScheduleOutlined from '@mui/icons-material/ScheduleOutlined';
import {
  Button,
  CardActionArea,
  Drawer,
  IconButton,
  List,
  ListItem,
  ListItemButton,
} from '@mui/material';
import { Link, NavLink, Route, Routes, useLocation } from 'react-router';
import BackendStatus from './BackendStatus';

const sections = [
  {
    path: '/venues',
    label: 'Venues',
    description: 'Manage facilities, courts and operating details.',
    emptyMessage: 'Venue records will appear here when the venue API is connected.',
    icon: LocationOnOutlined,
  },
  {
    path: '/availability',
    label: 'Availability',
    description: 'Review sessions and plan court availability.',
    emptyMessage: 'Court schedules will appear here when the availability API is connected.',
    icon: ScheduleOutlined,
  },
  {
    path: '/bookings',
    label: 'Bookings',
    description: 'View reservations and follow booking activity.',
    emptyMessage: 'Reservations will appear here when the booking API is connected.',
    icon: CalendarMonthOutlined,
  },
];

const navigation = [{ path: '/', label: 'Overview', icon: GridViewRounded }, ...sections];

function WorkspaceNavigation({ onNavigate }: { onNavigate?: () => void }) {
  return (
    <>
      <Link className="brand" to="/" onClick={onNavigate}>
        <span className="brand-mark" aria-hidden="true">
          <span />
        </span>
        PlaySlot
      </Link>
      <nav className="workspace-nav" aria-label="Workspace">
        <p className="nav-label">Workspace</p>
        <List disablePadding className="nav-list">
          {navigation.map(({ path, label, icon: Icon }) => (
            <ListItem disablePadding key={path}>
              <ListItemButton
                component={NavLink}
                to={path}
                end
                onClick={onNavigate}
                className="nav-link"
              >
                <Icon fontSize="small" />
                <span>{label}</span>
              </ListItemButton>
            </ListItem>
          ))}
        </List>
      </nav>
    </>
  );
}

function Overview() {
  return (
    <>
      <section className="hero" aria-labelledby="overview-heading">
        <img className="hero-photo" src={`${import.meta.env.BASE_URL}court-banner.jpg`} alt="" />
        <div className="hero-content">
          <h1 id="overview-heading">Venue operations</h1>
          <p>Manage facilities and review court bookings from your partner workspace.</p>
          <Button
            component={Link}
            to="/venues"
            variant="contained"
            endIcon={<ArrowForwardRounded />}
            className="hero-action"
          >
            View venues
          </Button>
        </div>
      </section>

      <section className="workspace-tools" aria-labelledby="tools-heading">
        <h2 id="tools-heading">Workspace tools</h2>
        <div className="tool-grid">
          {sections.map(({ path, label, description, icon: Icon }) => (
            <CardActionArea key={path} component={Link} to={path} className="tool-card">
              <div className="tool-card-top">
                <span className="tool-icon">
                  <Icon />
                </span>
                <ArrowForwardRounded className="tool-arrow" fontSize="small" />
              </div>
              <h3>{label}</h3>
              <p>{description}</p>
            </CardActionArea>
          ))}
        </div>
      </section>
    </>
  );
}

function SectionPage({ section }: { section: (typeof sections)[number] }) {
  const { label, description, emptyMessage, icon: Icon } = section;
  return (
    <section className="section-page">
      <h1>{label}</h1>
      <p>{description}</p>
      <div className="section-empty">
        <span className="tool-icon">
          <Icon />
        </span>
        <p>{emptyMessage}</p>
      </div>
    </section>
  );
}

function NotFound() {
  return (
    <section className="section-page">
      <h1>Page not found</h1>
      <p>Check the address or return to the workspace overview.</p>
      <Button component={Link} to="/" variant="contained">
        Back to overview
      </Button>
    </section>
  );
}

export default function App() {
  const [menuOpen, setMenuOpen] = useState(false);
  const { pathname } = useLocation();
  const normalizedPath = pathname.replace(/\/+$/, '') || '/';
  const currentPage = navigation.find(({ path }) => path === normalizedPath);
  const pageTitle = currentPage?.label ?? 'Page not found';

  useEffect(() => {
    document.title = `${pageTitle} | PlaySlot`;
  }, [pageTitle]);

  return (
    <div className="workspace">
      <a className="skip-link" href="#main-content">
        Skip to content
      </a>
      <aside className="desktop-sidebar">
        <WorkspaceNavigation />
      </aside>
      <Drawer
        open={menuOpen}
        onClose={() => setMenuOpen(false)}
        slotProps={{ paper: { className: 'mobile-sidebar' } }}
      >
        <WorkspaceNavigation onNavigate={() => setMenuOpen(false)} />
      </Drawer>

      <div className="workspace-body">
        <header className="top-bar">
          <div className="top-bar-start">
            <IconButton
              className="mobile-menu"
              aria-label="Open workspace menu"
              aria-expanded={menuOpen}
              onClick={() => setMenuOpen(true)}
            >
              <MenuRounded />
            </IconButton>
            <nav aria-label="Breadcrumb" className="breadcrumb">
              <Link to="/">Workspace</Link>
              <ChevronRightRounded fontSize="small" aria-hidden="true" />
              <span aria-current="page">{pageTitle}</span>
            </nav>
          </div>
          <div className="top-bar-end">
            <BackendStatus />
            <span className="portal-label">Partner portal</span>
          </div>
        </header>

        <main className="main-content" id="main-content" tabIndex={-1}>
          <Routes>
            <Route index element={<Overview />} />
            {sections.map((section) => (
              <Route
                key={section.path}
                path={section.path}
                element={<SectionPage section={section} />}
              />
            ))}
            <Route path="*" element={<NotFound />} />
          </Routes>
        </main>
      </div>
    </div>
  );
}
