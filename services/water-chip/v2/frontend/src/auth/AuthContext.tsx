import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useMemo,
  useState,
  type ReactNode,
} from 'react';
import { createApi, type Api } from '../api/endpoints';
import { setUnauthorizedHandler } from '../api/client';
import type { Operator } from '../api/types';
import { clearSession, loadSession, saveSession, type StoredSession } from './storage';

interface AuthContextValue {
  operator: Operator | null;
  token: string | null;
  api: Api;
  setSession: (token: string, operator: Operator) => void;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const [session, setSessionState] = useState<StoredSession | null>(() => loadSession());

  const api = useMemo(
    () =>
      createApi({
        get token() {
          return session?.token ?? null;
        },
      }),
    [session],
  );

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setSessionState(null);
      clearSession();
    });
    return () => setUnauthorizedHandler(null);
  }, []);

  const setSession = useCallback((token: string, operator: Operator) => {
    const next = { token, operator };
    saveSession(next);
    setSessionState(next);
  }, []);

  const logout = useCallback(async () => {
    try {
      await api.logout();
    } catch {
      // Even if the station cannot confirm logout, drop the local session.
    }
    clearSession();
    setSessionState(null);
  }, [api]);

  const value = useMemo<AuthContextValue>(
    () => ({
      operator: session?.operator ?? null,
      token: session?.token ?? null,
      api,
      setSession,
      logout,
    }),
    [session, api, setSession, logout],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within AuthProvider');
  }
  return ctx;
}
