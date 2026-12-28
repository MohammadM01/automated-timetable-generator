import React, { createContext, useCallback, useContext, useEffect, useState } from "react";
import { useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "react-router-dom";
import { ApiClientError, setUnauthorizedHandler } from "../../lib/api/client";
import type { CurrentUserResponse, LoginRequest, RegisterSchoolRequest } from "../../types/api";
import { authApi } from "./authApi";

interface AuthContextValue {
  user: CurrentUserResponse | null;
  loading: boolean;
  sessionExpiredNotice: boolean;
  clearSessionExpiredNotice: () => void;
  login: (payload: LoginRequest) => Promise<CurrentUserResponse>;
  register: (payload: RegisterSchoolRequest) => Promise<CurrentUserResponse>;
  logout: () => Promise<void>;
  refreshSession: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | null>(null);

export function AuthProvider({ children }: { children: React.ReactNode }) {
  const [user, setUser] = useState<CurrentUserResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [sessionExpiredNotice, setSessionExpiredNotice] = useState(false);
  const queryClient = useQueryClient();
  const navigate = useNavigate();

  const refreshSession = useCallback(async () => {
    try {
      const me = await authApi.me();
      setUser(me);
    } catch (err) {
      if (err instanceof ApiClientError && err.status === 401) {
        setUser(null);
      } else {
        setUser(null);
      }
    } finally {
      setLoading(false);
    }
  }, []);

  useEffect(() => {
    void refreshSession();
  }, [refreshSession]);

  useEffect(() => {
    setUnauthorizedHandler(() => {
      setUser(null);
      setSessionExpiredNotice(true);
      queryClient.clear();
      navigate("/login", { replace: true });
    });
    return () => setUnauthorizedHandler(null);
  }, [navigate, queryClient]);

  const login = useCallback(async (payload: LoginRequest) => {
    queryClient.clear();
    const me = await authApi.login(payload);
    setSessionExpiredNotice(false);
    setUser(me);
    return me;
  }, [queryClient]);

  const register = useCallback(async (payload: RegisterSchoolRequest) => {
    queryClient.clear();
    const me = await authApi.register(payload);
    setSessionExpiredNotice(false);
    setUser(me);
    return me;
  }, [queryClient]);

  const logout = useCallback(async () => {
    try {
      await authApi.logout();
    } finally {
      queryClient.clear();
      setUser(null);
      window.location.replace("/");
    }
  }, [queryClient]);

  const clearSessionExpiredNotice = useCallback(() => setSessionExpiredNotice(false), []);

  return (
    <AuthContext.Provider
      value={{
        user,
        loading,
        sessionExpiredNotice,
        clearSessionExpiredNotice,
        login,
        register,
        logout,
        refreshSession,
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
