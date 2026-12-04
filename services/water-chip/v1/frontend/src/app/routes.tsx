import { Navigate, Route, Routes, useLocation } from 'react-router-dom';
import type { ReactNode } from 'react';
import { useAuth } from '../auth/AuthContext';
import LoginPage from '../pages/LoginPage';
import RegisterPage from '../pages/RegisterPage';
import DashboardPage from '../pages/DashboardPage';
import StationsPage from '../pages/stations/StationsPage';
import StationNewPage from '../pages/stations/StationNewPage';
import StationDetailPage from '../pages/stations/StationDetailPage';
import FirmwarePage from '../pages/firmware/FirmwarePage';
import ChipsPage from '../pages/chips/ChipsPage';
import ChipNewPage from '../pages/chips/ChipNewPage';
import ChipDetailPage from '../pages/chips/ChipDetailPage';
import DiagnosticReportPage from '../pages/diagnostics/DiagnosticReportPage';
import IncidentsPage from '../pages/incidents/IncidentsPage';
import IncidentDetailPage from '../pages/incidents/IncidentDetailPage';
import TerminalShell from '../components/layout/TerminalShell';

function RequireAuth({ children }: { children: ReactNode }) {
  const { token } = useAuth();
  const location = useLocation();
  if (!token) {
    return <Navigate to="/login" state={{ from: location.pathname }} replace />;
  }
  return <TerminalShell>{children}</TerminalShell>;
}

export default function AppRoutes() {
  return (
    <Routes>
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />
      <Route
        path="/"
        element={
          <RequireAuth>
            <DashboardPage />
          </RequireAuth>
        }
      />
      <Route
        path="/stations"
        element={
          <RequireAuth>
            <StationsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/stations/new"
        element={
          <RequireAuth>
            <StationNewPage />
          </RequireAuth>
        }
      />
      <Route
        path="/stations/:stationId"
        element={
          <RequireAuth>
            <StationDetailPage />
          </RequireAuth>
        }
      />
      <Route
        path="/firmware"
        element={
          <RequireAuth>
            <FirmwarePage />
          </RequireAuth>
        }
      />
      <Route
        path="/chips"
        element={
          <RequireAuth>
            <ChipsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/chips/new"
        element={
          <RequireAuth>
            <ChipNewPage />
          </RequireAuth>
        }
      />
      <Route
        path="/chips/:chipId"
        element={
          <RequireAuth>
            <ChipDetailPage />
          </RequireAuth>
        }
      />
      <Route
        path="/diagnostics/:reportId"
        element={
          <RequireAuth>
            <DiagnosticReportPage />
          </RequireAuth>
        }
      />
      <Route
        path="/incidents"
        element={
          <RequireAuth>
            <IncidentsPage />
          </RequireAuth>
        }
      />
      <Route
        path="/incidents/:incidentId"
        element={
          <RequireAuth>
            <IncidentDetailPage />
          </RequireAuth>
        }
      />
      <Route path="*" element={<Navigate to="/" replace />} />
    </Routes>
  );
}
