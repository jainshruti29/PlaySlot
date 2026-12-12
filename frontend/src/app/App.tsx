import { lazy, Suspense, useEffect, useRef, useState } from 'react';
import ArrowForwardRounded from '@mui/icons-material/ArrowForwardRounded';
import AdminPanelSettingsOutlined from '@mui/icons-material/AdminPanelSettingsOutlined';
import CalendarMonthOutlined from '@mui/icons-material/CalendarMonthOutlined';
import ChevronRightRounded from '@mui/icons-material/ChevronRightRounded';
import GridViewRounded from '@mui/icons-material/GridViewRounded';
import LocationOnOutlined from '@mui/icons-material/LocationOnOutlined';
import MenuRounded from '@mui/icons-material/MenuRounded';
import ScheduleOutlined from '@mui/icons-material/ScheduleOutlined';
import {
  Button,
  Alert,
  CardActionArea,
  Drawer,
  IconButton,
  List,
  ListItem,
  ListItemButton,
} from '@mui/material';
import { Link, NavLink, Navigate, Outlet, Route, Routes, useLocation } from 'react-router';
import BackendStatus from './BackendStatus';
import AuthPage from '../auth/AuthPage';
import { session, useSession } from '../auth/session';
import DiscoveryPage from '../discovery/DiscoveryPage';
import { BookingDetailsPage, BookingHistoryPage, CheckoutPage } from '../booking/BookingPages';

const VenueDashboard = lazy(() => import('../venue/VenueDashboard'));
const AdminDashboard = lazy(() => import('../admin/AdminDashboard'));
const VenueDetailsPage = lazy(() => import('../discovery/VenueDetailsPage'));

function DiscoveryLayout() {
  const { pathname } = useLocation();
  return (
    <>
      <div hidden={pathname !== '/'}>
        <DiscoveryPage />
      </div>
      <Outlet />
    </>
  );
}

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
    emptyMessage: 'You have no bookings yet.',
    icon: CalendarMonthOutlined,
  },
];

const navigation = [
  { path: '/', label: 'Discover', icon: LocationOnOutlined },
  { path: '/workspace', label: 'Overview', icon: GridViewRounded },
  ...sections,
];
const adminNavigation = {
  path: '/admin',
  label: 'Administration',
  icon: AdminPanelSettingsOutlined,
};

const accountPages = new Map([
  ['/admin', adminNavigation.label],
  ['/checkout', 'Checkout'],
  ['/account', 'Account'],
  ['/login', 'Sign in'],
  ['/register', 'Create account'],
  ['/recover', 'Reset password'],
  ['/verify-email', 'Verify email'],
]);

function RequireSession() {
  const { profile } = useSession();
  const { pathname, search } = useLocation();
  return profile ? (
    <Outlet />
  ) : (
    <Navigate to="/login" state={{ from: pathname + search }} replace />
  );
}

function Account() {
  const { profile } = useSession();
  const { state } = useLocation();
  if (!profile) return null;
  const message = typeof state?.message === 'string' ? state.message : '';
  return (
    <section className="auth-card" aria-labelledby="account-heading">
      <h1 id="account-heading">Your account</h1>
      {message && (
        <Alert severity="success" role="status">
          {message}
        </Alert>
      )}
      {profile.displayName && <p>{profile.displayName}</p>}
      <p>{profile.email}</p>
      {profile.emailVerified ? (
        <p>Email verified</p>
      ) : (
        <Button component={Link} to="/verify-email" variant="outlined">
          Verify email
        </Button>
      )}
    </section>
  );
}

function WorkspaceNavigation({ onNavigate }: { onNavigate?: () => void }) {
  const { profile } = useSession();
  const links = profile?.platformRoles.includes('ADMIN')
    ? [...navigation, adminNavigation]
    : navigation;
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
          {links.map(({ path, label, icon: Icon }) => (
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
  const { profile } = useSession();
  const [menuOpen, setMenuOpen] = useState(false);
  const { pathname } = useLocation();
  const main = useRef<HTMLElement>(null);
  const previousPath = useRef(pathname);
  const normalizedPath = pathname.replace(/\/+$/, '') || '/';
  const currentPage = navigation.find(({ path }) => path === normalizedPath);
  const pageTitle =
    currentPage?.label ??
    accountPages.get(normalizedPath) ??
    (normalizedPath.startsWith('/discover/venues/')
      ? 'Venue details'
      : normalizedPath.startsWith('/bookings/')
        ? 'Booking status'
        : 'Page not found');

  useEffect(() => {
    document.title = `${pageTitle} | PlaySlot`;
  }, [pageTitle]);

  useEffect(() => {
    if (previousPath.current === pathname) return;
    previousPath.current = pathname;
    main.current?.focus();
  }, [pathname]);

  return (
    <div className="workspace">
      <a className="skip-link" href="#main-content" tabIndex={0}>
        Skip to content
      </a>
      <aside className="desktop-sidebar">
        <WorkspaceNavigation />
      </aside>
      <Drawer
        open={menuOpen}
        onClose={() => setMenuOpen(false)}
        slotProps={{ paper: { className: 'mobile-sidebar', 'aria-label': 'Workspace menu' } }}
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
            {profile ? (
              <>
                <Button component={Link} to="/account">
                  Account
                </Button>
                <Button onClick={() => void session.logout()}>Sign out</Button>
              </>
            ) : (
              <Button component={Link} to="/login">
                Sign in
              </Button>
            )}
          </div>
        </header>

        <main ref={main} className="main-content" id="main-content" tabIndex={-1}>
          <Routes>
            <Route element={<DiscoveryLayout />}>
              <Route index element={null} />
              <Route
                path="/discover/venues/:venueId"
                element={
                  <Suspense fallback={<p role="status">Loading venue details…</p>}>
                    <VenueDetailsPage />
                  </Suspense>
                }
              />
            </Route>
            <Route path="/login" element={<AuthPage key="login" mode="login" />} />
            <Route path="/register" element={<AuthPage key="register" mode="register" />} />
            <Route path="/recover" element={<AuthPage key="recover" mode="recover" />} />
            <Route path="/verify-email" element={<AuthPage key="verify" mode="verify" />} />
            <Route element={<RequireSession />}>
              <Route path="/workspace" element={<Overview />} />
              <Route path="/account" element={<Account />} />
              <Route
                path="/admin"
                element={
                  <Suspense fallback={<p role="status">Loading administration…</p>}>
                    <AdminDashboard />
                  </Suspense>
                }
              />
              <Route path="/checkout" element={<CheckoutPage />} />
              <Route path="/bookings/:bookingId" element={<BookingDetailsPage />} />
              {sections.map((section) => (
                <Route
                  key={section.path}
                  path={section.path}
                  element={
                    section.path === '/venues' ? (
                      <Suspense fallback={<p role="status">Loading venue management…</p>}>
                        <VenueDashboard />
                      </Suspense>
                    ) : section.path === '/bookings' ? (
                      <BookingHistoryPage />
                    ) : (
                      <SectionPage section={section} />
                    )
                  }
                />
              ))}
            </Route>
            <Route path="*" element={<NotFound />} />
          </Routes>
        </main>
      </div>
    </div>
  );
}
