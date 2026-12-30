import React, { useMemo, useState } from "react";
import { Link, Navigate, useLocation, useNavigate } from "react-router-dom";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { motion } from "motion/react";
import {
  AlertCircle,
  ArrowLeft,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { Button } from "../../components/ui/Button";
import { Field, Input, PasswordInput } from "../../components/ui/Input";
import { ApiClientError } from "../../lib/api/client";
import { useAuth } from "./AuthProvider";

const loginSchema = z.object({
  email: z.string().trim().email("Enter a valid email address.").max(254),
  password: z.string().min(1, "Enter your password.").max(128),
});

const registerSchema = z.object({
  schoolName: z.string().trim().min(2, "School name must be at least 2 characters.").max(160),
  principalName: z.string().trim().min(2, "Your name must be at least 2 characters.").max(120),
  timezone: z.string().trim().min(1, "Select your school timezone.").max(64),
  email: z.string().trim().email("Enter a valid email address.").max(254),
  password: z
    .string()
    .min(12, "Use at least 12 characters for a strong school account password.")
    .max(128),
});

type LoginValues = z.infer<typeof loginSchema>;
type RegisterValues = z.infer<typeof registerSchema>;

const TIMEZONES = [
  "Asia/Kolkata",
  "Asia/Dubai",
  "Europe/London",
  "Europe/Berlin",
  "America/New_York",
  "America/Chicago",
  "America/Los_Angeles",
  "Asia/Singapore",
  "Australia/Sydney",
  "UTC",
];

function AuthLayout({
  title,
  subtitle,
  children,
  footer,
}: {
  title: string;
  subtitle: string;
  children: React.ReactNode;
  footer: React.ReactNode;
}) {
  return (
    <div className="grid min-h-screen bg-[var(--ism-bg)] lg:grid-cols-2">
      <div className="hidden flex-col justify-between bg-[var(--ism-surface-muted)] p-10 lg:flex">
        <Link className="self-start" to="/"><BrandLogo /></Link>
        <div className="mx-auto max-w-[520px] py-10">
          <img src="/campus.svg" width="570" height="354" alt="" />
          <h2 className="mt-6 text-center text-3xl font-semibold tracking-tight">Your school week, in one place.</h2>
          <p className="mx-auto mt-3 max-w-sm text-center text-[var(--ism-text-secondary)]">Plan classes, check teacher availability and share timetables with your team.</p>
        </div>
        <div />
      </div>

      {/* Focused Form Panel */}
      <div className="flex flex-col px-4 py-6 sm:px-8 lg:justify-center lg:px-14 lg:py-20">
        <div className="mb-8 flex items-center justify-between lg:hidden">
          <Link to="/">
            <BrandLogo />
          </Link>
          <ThemeToggle />
        </div>

        <div className="hidden lg:flex lg:fixed lg:right-6 lg:top-6">
          <ThemeToggle />
        </div>

        <motion.div
          initial={{ opacity: 1, y: 0 }}
          animate={{ opacity: 1, y: 0 }}
          transition={{ duration: 0.2 }}
          className="mx-auto w-full max-w-[430px]"
        >
          <Link
            to="/"
            className="mb-7 inline-flex items-center gap-1.5 text-[13.5px] font-medium text-[var(--ism-text-secondary)] hover:text-[var(--ism-text)] transition-colors"
          >
            <ArrowLeft className="h-3.5 w-3.5" /> Back to home
          </Link>

          <h1 className="text-[28px] sm:text-[30px] font-semibold tracking-[-0.03em] text-[var(--ism-text)]">
            {title}
          </h1>
          <p className="mt-2 text-[14.5px] leading-relaxed text-[var(--ism-text-secondary)]">
            {subtitle}
          </p>

          <div className="mt-7">{children}</div>
          <div className="mt-7 border-t border-[var(--ism-border)] pt-5 text-center text-[14px] text-[var(--ism-text-secondary)]">
            {footer}
          </div>
        </motion.div>
      </div>
    </div>
  );
}

export function LoginPage() {
  const { user, authStatus, login, sessionExpiredNotice, clearSessionExpiredNotice } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [serverError, setServerError] = useState<{
    message: string;
    correlationId?: string | null;
  } | null>(null);

  const from = (location.state as { from?: string } | null)?.from || "/app/dashboard";
  const safeTarget = from.startsWith("/app") ? from : "/app/dashboard";

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<LoginValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: { email: "", password: "" },
  });

  if (authStatus === "loading") {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-4 bg-[var(--ism-bg)] px-4">
        <BrandLogo />
        <p className="text-[14px] text-[var(--ism-text-secondary)]">Checking your session…</p>
      </div>
    );
  }

  if (authStatus === "authenticated" && user) {
    return <Navigate to={safeTarget} replace />;
  }

  async function onSubmit(values: LoginValues) {
    setServerError(null);
    clearSessionExpiredNotice();
    try {
      await login(values);
      navigate(safeTarget, { replace: true });
    } catch (err) {
      if (err instanceof ApiClientError) {
        err.fieldErrors.forEach((fe) => {
          if (fe.field === "email" || fe.field === "password") {
            setError(fe.field, { message: fe.message });
          }
        });
        setServerError({ message: err.message, correlationId: err.correlationId });
      } else {
        setServerError({ message: "Unable to sign in right now. Please try again." });
      }
    }
  }

  return (
    <AuthLayout
      title="Welcome back"
      subtitle="Sign in with your school email to open your timetable workspace."
      footer={
        <>
          New to iSM Timetables?{" "}
          <Link to="/register" className="font-semibold text-[var(--ism-primary-text)] hover:underline">
            Create your timetable
          </Link>
        </>
      }
    >
      {sessionExpiredNotice && (
        <div
          role="status"
          className="mb-4 flex items-start gap-2.5 rounded-lg border border-[var(--ism-warning-border)] bg-[var(--ism-warning-bg)] p-3 text-[13px] text-[var(--ism-text)]"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-warning)]" />
          <span>Your previous sign-in expired. Please sign in again.</span>
        </div>
      )}
      {serverError && (
        <div
          role="alert"
          className="mb-4 flex items-start gap-2.5 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px] text-[var(--ism-text)]"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
          <div>
            <p>{serverError.message}</p>
            {serverError.correlationId && (
              <p className="mt-1 font-mono text-[11px] text-[var(--ism-text-muted)]">
                Ref: {serverError.correlationId}
              </p>
            )}
          </div>
        </div>
      )}

      <form onSubmit={handleSubmit(onSubmit)} className="space-y-4" noValidate>
        <Field label="Email address" htmlFor="login-email" error={errors.email?.message} required>
          <Input
            id="login-email"
            type="email"
            autoComplete="email"
            placeholder="principal@yourschool.edu"
            hasError={Boolean(errors.email)}
            className="h-10.5 text-[14.5px]"
            {...register("email")}
          />
        </Field>
        <Field label="Password" htmlFor="login-password" error={errors.password?.message} required>
          <PasswordInput
            id="login-password"
            autoComplete="current-password"
            placeholder="Enter your password"
            hasError={Boolean(errors.password)}
            className="h-10.5 text-[14.5px]"
            {...register("password")}
          />
        </Field>
        <Button type="submit" variant="primary" size="lg" loading={isSubmitting} className="mt-1 w-full">
          Sign in
        </Button>
      </form>
    </AuthLayout>
  );
}

export function RegisterPage() {
  const { user, authStatus, register: registerSchool } = useAuth();
  const navigate = useNavigate();
  const [serverError, setServerError] = useState<{
    message: string;
    correlationId?: string | null;
  } | null>(null);

  const defaultTz = useMemo(() => {
    try {
      const detected = Intl.DateTimeFormat().resolvedOptions().timeZone;
      return TIMEZONES.includes(detected) ? detected : "Asia/Kolkata";
    } catch {
      return "Asia/Kolkata";
    }
  }, []);

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<RegisterValues>({
    resolver: zodResolver(registerSchema),
    defaultValues: {
      schoolName: "",
      principalName: "",
      timezone: defaultTz,
      email: "",
      password: "",
    },
  });

  if (authStatus === "loading") {
    return (
      <div className="flex min-h-screen flex-col items-center justify-center gap-4 bg-[var(--ism-bg)] px-4">
        <BrandLogo />
        <p className="text-[14px] text-[var(--ism-text-secondary)]">Checking your session…</p>
      </div>
    );
  }

  if (authStatus === "authenticated" && user) {
    return <Navigate to="/app/dashboard" replace />;
  }

  async function onSubmit(values: RegisterValues) {
    setServerError(null);
    try {
      await registerSchool(values);
      navigate("/app/dashboard", { replace: true });
    } catch (err) {
      if (err instanceof ApiClientError) {
        err.fieldErrors.forEach((fe) => {
          if (
            fe.field === "schoolName" ||
            fe.field === "principalName" ||
            fe.field === "timezone" ||
            fe.field === "email" ||
            fe.field === "password"
          ) {
            setError(fe.field, { message: fe.message });
          }
        });
        setServerError({ message: err.message, correlationId: err.correlationId });
      } else {
        setServerError({
          message: "Unable to create your school workspace right now. Please try again.",
        });
      }
    }
  }

  return (
    <AuthLayout
      title="Create your school workspace"
      subtitle="Set up your school profile and principal account in under a minute."
      footer={
        <>
          Already have an account?{" "}
          <Link to="/login" className="font-semibold text-[var(--ism-primary-text)] hover:underline">
            Sign in
          </Link>
        </>
      }
    >
      {serverError && (
        <div
          role="alert"
          className="mb-4 flex items-start gap-2.5 rounded-lg border border-[var(--ism-danger-border)] bg-[var(--ism-danger-bg)] p-3 text-[13px] text-[var(--ism-text)]"
        >
          <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-[var(--ism-danger)]" />
          <div>
            <p>{serverError.message}</p>
            {serverError.correlationId && (
              <p className="mt-1 font-mono text-[11px] text-[var(--ism-text-muted)]">
                Ref: {serverError.correlationId}
              </p>
            )}
          </div>
        </div>
      )}

      <form onSubmit={handleSubmit(onSubmit)} className="space-y-4" noValidate>
        <Field label="School name" htmlFor="reg-school" error={errors.schoolName?.message} required>
          <Input
            id="reg-school"
            placeholder="e.g., Green Valley High School"
            hasError={Boolean(errors.schoolName)}
            className="h-10.5 text-[14.5px]"
            {...register("schoolName")}
          />
        </Field>
        <Field
          label="Principal full name"
          htmlFor="reg-name"
          error={errors.principalName?.message}
          required
        >
          <Input
            id="reg-name"
            autoComplete="name"
            placeholder="e.g., Dr. Anita Kulkarni"
            hasError={Boolean(errors.principalName)}
            className="h-10.5 text-[14.5px]"
            {...register("principalName")}
          />
        </Field>
        <Field label="School timezone" htmlFor="reg-tz" error={errors.timezone?.message} required>
          <select
            id="reg-tz"
            className="h-10.5 w-full rounded-lg border border-[var(--ism-border)] bg-[var(--ism-surface)] px-3 text-[14.5px] text-[var(--ism-text)] hover:border-[var(--ism-border-strong)]"
            {...register("timezone")}
          >
            {TIMEZONES.map((tz) => (
              <option key={tz} value={tz}>
                {tz}
              </option>
            ))}
          </select>
        </Field>
        <Field label="Work email" htmlFor="reg-email" error={errors.email?.message} required>
          <Input
            id="reg-email"
            type="email"
            autoComplete="email"
            placeholder="principal@yourschool.edu"
            hasError={Boolean(errors.email)}
            className="h-10.5 text-[14.5px]"
            {...register("email")}
          />
        </Field>
        <Field
          label="Password"
          htmlFor="reg-password"
          error={errors.password?.message}
          hint="Minimum 12 characters for a strong, secure password."
          required
        >
          <PasswordInput
            id="reg-password"
            autoComplete="new-password"
            placeholder="Create a strong password"
            hasError={Boolean(errors.password)}
            className="h-10.5 text-[14.5px]"
            {...register("password")}
          />
        </Field>
        <Button type="submit" variant="primary" size="lg" loading={isSubmitting} className="mt-1 w-full">
          Create your timetable
        </Button>
      </form>
    </AuthLayout>
  );
}
