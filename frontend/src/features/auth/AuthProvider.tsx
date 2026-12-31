import React, { createContext, useCallback, useContext, useEffect, useRef, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useLocation, useNavigate } from "react-router-dom";
import { ApiClientError, clearInMemoryCsrfToken, setUnauthorizedHandler } from "../../lib/api/client";
import type { CurrentUserResponse, LoginRequest, RegisterSchoolRequest } from "../../types/api";
import { authApi } from "./authApi";

export type AuthStatus = "loading" | "authenticated" | "unauthenticated" | "error";

interface AuthContextValue {
  user: CurrentUserResponse | null;
  authStatus: AuthStatus;
  loading: boolean;
  authError: string | null;
  sessionExpiredNotice: boolean;
  clearSessionExpiredNotice: () => void;
  login: (payload: LoginRequest) => Promise<CurrentUserResponse>;
  register: (payload: RegisterSchoolRequest) => Promise<CurrentUserResponse>;
  logout: () => Promise<void>;
  refreshSession: () => Promise<void>;
  updateSchoolName: (schoolName: string) => void;
}

const AuthContext = createContext<AuthContextValue | null>(null);
const AUTH_EVENT_KEY = "ism-auth-event";
const AUTH_CHANNEL_NAME = "ism-auth-sync";
const YEAR_KEY_PREFIX = "ism-selected-year:";

function clearUserStoredState() {
  try {
    const keysToRemove: string[] = [];
    for (let i = 0; i < localStorage.length; i++) {
      const k = localStorage.key(i);
      if (k && k.startsWith(YEAR_KEY_PREFIX)) {
        keysToRemove.push(k);
      }
    }
    keysToRemove.forEach((k) => localStorage.removeItem(k));
  } catch {
    // ignore storage errors
  }
}

export function broadcastSchoolResetEvent(schoolId: string, resetEpoch: number) {
  const payload = { type: "school-reset", schoolId, resetEpoch, ts: Date.now() };
  try {
    if (typeof BroadcastChannel !== "undefined") {
      const ch = new BroadcastChannel(AUTH_CHANNEL_NAME);
      ch.postMessage(payload);
      ch.close();
    }
  } catch {
    // ignore BroadcastChannel errors
  }
  try {
    localStorage.setItem(AUTH_EVENT_KEY, JSON.stringify(payload));
  } catch {
    // ignore storage errors
  }
}

function broadcastAuthEvent(type: "logout" | "login", userId?: string) {
  const payload = { type, userId: userId ?? null, ts: Date.now() };
  try {
    if (typeof BroadcastChannel !== "undefined") {
      const ch = new BroadcastChannel(AUTH_CHANNEL_NAME);
      ch.postMessage(payload);
      ch.close();
    }
  } catch {
    // ignore BroadcastChannel errors
  }
  try {
    localStorage.setItem(AUTH_EVENT_KEY, JSON.stringify(payload));
  } catch {
    // ignore storage errors
  }
}

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<CurrentUserResponse | null>(null);
  const [authStatus, setAuthStatus] = useState<AuthStatus>("loading");
  const [authError, setAuthError] = useState<string | null>(null);
  const [sessionExpiredNotice, setSessionExpiredNotice] = useState(false);

  const queryClient = useQueryClient();
  const navigate = useNavigate();
  const location = useLocation();

  // Monotonic epoch prevents stale in-flight /me responses from overwriting newer login/logout state.
  const epochRef = useRef(0);
  const meAbortRef = useRef<AbortController | null>(null);
  const expiredHandledRef = useRef(false);
  const locationRef = useRef(location);
  const userRef = useRef(user);

  useEffect(() => {
    locationRef.current = location;
  }, [location]);

  useEffect(() => {
    userRef.current = user;
  }, [user]);

  const clearClientSession = useCallback((showExpiredNotice: boolean) => {
    queryClient.clear();
    clearInMemoryCsrfToken();
    clearUserStoredState();
    setUser(null);
    setAuthError(null);
    setAuthStatus("unauthenticated");
    if (showExpiredNotice) {
      setSessionExpiredNotice(true);
    }
  }, [queryClient]);

  const refreshSession = useCallback(async (opts?: { silent?: boolean }) => {
    const myEpoch = ++epochRef.current;
    meAbortRef.current?.abort();
    const controller = new AbortController();
    meAbortRef.current = controller;

    if (!opts?.silent && !userRef.current) {
      setAuthStatus("loading");
      setAuthError(null);
    }

    try {
      const me = await authApi.me(controller.signal);
      if (myEpoch !== epochRef.current) return;
      expiredHandledRef.current = false;
      setAuthError(null);
      setUser(me);
      setAuthStatus("authenticated");
    } catch (err) {
      if (myEpoch !== epochRef.current) return;
      if (err instanceof ApiClientError && err.errorCode === "REQUEST_CANCELLED") return;

      if (err instanceof ApiClientError && err.status === 401) {
        const hadUser = Boolean(userRef.current);
        clearClientSession(hadUser && !expiredHandledRef.current);
        if (hadUser) expiredHandledRef.current = true;
      } else {
        // Temporary network/5xx/cold-start failure: never falsely log out a valid session.
        const msg =
          err instanceof ApiClientError
            ? err.message
            : "We could not verify your session right now. Please try again.";
        setAuthError(msg);
        if (!userRef.current) {
          setAuthStatus("error");
        }
      }
    }
  }, [clearClientSession]);

  // Initial session restoration on mount
  useEffect(() => {
    void refreshSession();
    return () => {
      meAbortRef.current?.abort();
    };
  }, [refreshSession]);

  // Re-verify session when browser restores page from Back/Forward Cache (bfcache)
  useEffect(() => {
    const onPageShow = (event: PageTransitionEvent) => {
      if (event.persisted) {
        void refreshSession({ silent: false });
      }
    };
    window.addEventListener("pageshow", onPageShow);
    return () => window.removeEventListener("pageshow", onPageShow);
  }, [refreshSession]);

  // Cross-tab login/logout synchronization via BroadcastChannel + storage event fallback
  useEffect(() => {
    const handleRemote = (msg: { type?: string; userId?: string | null; schoolId?: string }) => {
      if (msg.type === "school-reset") {
        void queryClient.cancelQueries();
        queryClient.clear();
        clearUserStoredState();
        try {
          sessionStorage.clear();
        } catch {
          // ignore storage errors
        }
        if (locationRef.current.pathname.startsWith("/app")) {
          navigate("/app/dashboard", { replace: true, state: { schoolResetSuccess: true } });
        }
        return;
      }
      if (msg.type === "logout") {
        epochRef.current++;
        meAbortRef.current?.abort();
        expiredHandledRef.current = false;
        clearClientSession(false);
        const curPath = locationRef.current.pathname;
        if (curPath.startsWith("/app")) {
          navigate("/login", { replace: true });
        }
      } else if (msg.type === "login") {
        // If another tab logged into a different account (or logged in while this tab was logged out),
        // clear any previous user's cache and re-verify session against the server cookie.
        if (msg.userId && userRef.current && userRef.current.userId !== msg.userId) {
          queryClient.clear();
          clearUserStoredState();
        }
        void refreshSession({ silent: true });
      }
    };

    let ch: BroadcastChannel | null = null;
    try {
      if (typeof BroadcastChannel !== "undefined") {
        ch = new BroadcastChannel(AUTH_CHANNEL_NAME);
        ch.onmessage = (e: MessageEvent) => handleRemote(e.data ?? {});
      }
    } catch {
      ch = null;
    }

    const onStorage = (e: StorageEvent) => {
      if (e.key !== AUTH_EVENT_KEY || !e.newValue) return;
      try {
        handleRemote(JSON.parse(e.newValue) as { type?: string; userId?: string | null });
      } catch {
        // ignore malformed payload
      }
    };
    window.addEventListener("storage", onStorage);
    return () => {
      ch?.close();
      window.removeEventListener("storage", onStorage);
    };
  }, [clearClientSession, navigate, queryClient, refreshSession]);

  // Global 401 expiry interceptor (deduplicated + preserves intended destination)
  useEffect(() => {
    setUnauthorizedHandler(() => {
      if (expiredHandledRef.current) return;
      const cur = locationRef.current;
      const onGuestRoute = cur.pathname === "/login" || cur.pathname === "/register" || cur.pathname === "/";
      expiredHandledRef.current = true;
      epochRef.current++;
      meAbortRef.current?.abort();
      clearClientSession(!onGuestRoute);
      if (cur.pathname.startsWith("/app")) {
        const from = cur.pathname + cur.search;
        navigate("/login", { replace: true, state: { from } });
      }
    });
    return () => setUnauthorizedHandler(null);
  }, [clearClientSession, navigate]);

  const login = useCallback(async (payload: LoginRequest) => {
    const myEpoch = ++epochRef.current;
    meAbortRef.current?.abort();
    queryClient.clear();
    clearUserStoredState();
    const me = await authApi.login(payload);
    if (myEpoch === epochRef.current) {
      expiredHandledRef.current = false;
      setSessionExpiredNotice(false);
      setAuthError(null);
      setUser(me);
      setAuthStatus("authenticated");
      broadcastAuthEvent("login", me.userId);
    }
    return me;
  }, [queryClient]);

  const register = useCallback(async (payload: RegisterSchoolRequest) => {
    const myEpoch = ++epochRef.current;
    meAbortRef.current?.abort();
    queryClient.clear();
    clearUserStoredState();
    const me = await authApi.register(payload);
    if (myEpoch === epochRef.current) {
      expiredHandledRef.current = false;
      setSessionExpiredNotice(false);
      setAuthError(null);
      setUser(me);
      setAuthStatus("authenticated");
      broadcastAuthEvent("login", me.userId);
    }
    return me;
  }, [queryClient]);

  const logout = useCallback(async () => {
    const myEpoch = ++epochRef.current;
    meAbortRef.current?.abort();
    try {
      await authApi.logout();
    } catch (err) {
      // If server reports 401, the session is already gone — proceed with client cleanup.
      // Any other error (5xx, network) must NOT falsely claim logout succeeded.
      if (!(err instanceof ApiClientError && err.status === 401)) {
        throw err;
      }
    }
    if (myEpoch === epochRef.current) {
      expiredHandledRef.current = false;
      clearClientSession(false);
      broadcastAuthEvent("logout");
      navigate("/", { replace: true });
    }
  }, [clearClientSession, navigate]);

  const updateSchoolName = useCallback((schoolName: string) => {
    setUser((prev) =>
      prev
        ? {
            ...prev,
            membership: {
              ...prev.membership,
              schoolName,
            },
          }
        : prev
    );
  }, []);

  const clearSessionExpiredNotice = useCallback(() => setSessionExpiredNotice(false), []);

  return (
    <AuthContext.Provider
      value={{
        user,
        authStatus,
        loading: authStatus === "loading",
        authError,
        sessionExpiredNotice,
        clearSessionExpiredNotice,
        login,
        register,
        logout,
        refreshSession: () => refreshSession(),
        updateSchoolName,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
}

export function useAuth() {
  const ctx = useContext(AuthContext);
  if (!ctx) throw new Error("useAuth must be used inside AuthProvider");
  return ctx;
}

/** Safe optional hook for pages also rendered in standalone demo mode outside AuthProvider. */
export function useOptionalAuth() {
  return useContext(AuthContext);
}
