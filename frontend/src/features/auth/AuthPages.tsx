import React, { useMemo, useState } from "react";
import { Link, useLocation, useNavigate } from "react-router-dom";
import { useForm } from "react-hook-form";
import { zodResolver } from "@hookform/resolvers/zod";
import { z } from "zod";
import { motion } from "motion/react";
import {
  AlertCircle,
  ArrowLeft,
  CalendarClock,
  CheckCircle2,
  LockKeyhole,
  ShieldCheck,
  Sparkles,
} from "lucide-react";
import { BrandLogo } from "../../components/shared/BrandLogo";
import { ThemeToggle } from "../../components/shared/ThemeToggle";
import { Button } from "../../components/ui/Button";
import { Field, Input, PasswordInput } from "../../components/ui/Input";
import { ApiClientError } from "../../lib/api/client";
import { useAuth } from "./AuthProvider";
import { buildDemoTimetable } from "../demo/demoAdapter";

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
  const miniPreview = useMemo(() => buildDemoTimetable(0, 1), []);
  const sampleDays = miniPreview.days.slice(0, 5);
  const sampleRows = miniPreview.rows.filter((r) => r.kind === "period").slice(0, 4);

  return (
    <div className="grid min-h-screen bg-[var(--ism-bg)] lg:grid-cols-[1.08fr_0.92fr]">
      {/* Distinctive Deep Midnight-Navy Product Showcase Panel */}
      <div className="relative hidden flex-col justify-between overflow-hidden bg-[#0B1220] p-10 text-white lg:flex">
        <div
          aria-hidden="true"
          className="ism-grid-bg-dark pointer-events-none absolute inset-0 [mask-image:radial-gradient(ellipse_90%_80%_at_30%_30%,black_30%,transparent_100%)]"
        />

        <div className="relative z-10 flex items-center justify-between">
          <Link to="/">
            <BrandLogo inverted />
          </Link>
          <span className="rounded-full border border-white/15 bg-white/5 px-3 py-1 text-[12px] font-medium text-slate-300">
            School Workspace
          </span>
        </div>

        <div className="relative z-10 mx-auto w-full max-w-[500px] space-y-7">
          <div>
            <h2 className="text-[32px] font-semibold tracking-[-0.035em] text-white leading-[1.15]">
              Calm, conflict-free scheduling for every term.
            </h2>
            <p className="mt-3 text-[15px] leading-relaxed text-slate-300">
              Bring your bell schedule, teachers, classes, and weekly subject hours together in one
              private workspace built for principals.
            </p>
          </div>

          {/* Elevated Schedule Visualization Card */}
          <div className="rounded-2xl border border-white/12 bg-[#111927]/95 p-4 shadow-[0_24px_60px_rgba(0,0,0,0.45)] backdrop-blur-sm">
            <div className="mb-3 flex items-center justify-between">
              <div className="flex items-center gap-2">
                <span className="text-[12.5px] font-semibold text-white">Class V G1</span>
                <span className="rounded bg-white/10 px-1.5 py-0.5 text-[10.5px] font-medium text-slate-300">
                  Mon–Fri
                </span>
              </div>
              <span className="inline-flex items-center gap-1 rounded-full bg-emerald-500/15 px-2.5 py-0.5 text-[11px] font-medium text-emerald-300">
                <CheckCircle2 className="h-3 w-3" /> 0 conflicts
              </span>
            </div>

            <div className="grid grid-cols-5 gap-2">
              {sampleDays.map((d) => (
                <div key={d.dayId} className="space-y-1.5">
                  <div className="pb-0.5 text-center text-[10.5px] font-semibold uppercase tracking-wide text-slate-400">
                    {d.shortLabel}
                  </div>
                  {sampleRows.map((r) => {
                    const cell = miniPreview.cells[`${d.dayId}:${r.rowId}`];
                    if (!cell || cell.kind !== "lesson") {
                      return (
                        <div
                          key={r.rowId}
                          className="h-10 rounded-md border border-dashed border-white/10 bg-white/[0.03]"
                        />
                      );
                    }
                    return (
                      <div
                        key={r.rowId}
                        style={{
                          background: `color-mix(in srgb, ${cell.color} 22%, #111927)`,
                          borderColor: `color-mix(in srgb, ${cell.color} 45%, #1e293b)`,
                        }}
                        className="relative flex h-10 flex-col justify-center rounded-md border px-2 py-1"
                      >
                        <span
                          className="absolute bottom-1.5 left-0 top-1.5 w-[3px] rounded-full"
                          style={{ backgroundColor: cell.color }}
                          aria-hidden="true"
                        />
                        <span className="pl-1.5 text-[10.5px] font-semibold leading-tight text-slate-100 truncate">
                          {cell.subjectCode}
                        </span>
                        <span className="pl-1.5 text-[9.5px] leading-tight text-slate-300/80 truncate">
                          {cell.locked ? "Locked" : cell.secondaryLabel.replace("Teacher ", "")}
                        </span>
                        {cell.locked && (
                          <LockKeyhole className="absolute right-1.5 top-1.5 h-2.5 w-2.5 text-slate-300/80" />
                        )}
                      </div>
                    );
                  })}
                </div>
              ))}
            </div>

            {/* Compact Workload Indicator Strip */}
            <div className="mt-4 flex items-center justify-between gap-4 border-t border-white/10 pt-3">
              <div className="flex-1">
                <div className="mb-1 flex items-center justify-between text-[11px] text-slate-300">
                  <span>Weekly balance</span>
                  <span className="font-semibold text-emerald-300 tabular-nums">1,096 / 1,096</span>
                </div>
                <div className="h-1.5 overflow-hidden rounded-full bg-white/10">
                  <div className="h-full w-full rounded-full bg-gradient-to-r from-indigo-400 to-emerald-400" />
                </div>
              </div>
              <div className="text-right">
                <p className="text-[11px] text-slate-400">Staff</p>
                <p className="text-[13px] font-semibold text-white tabular-nums">44 ready</p>
              </div>
            </div>
          </div>

          {/* Three Crisp Principal Benefits */}
          <div className="grid grid-cols-3 gap-3 text-[12px] text-slate-300">
            <div className="flex items-start gap-2 rounded-lg border border-white/8 bg-white/[0.03] p-2.5">
              <Sparkles className="mt-0.5 h-3.5 w-3.5 shrink-0 text-indigo-300" />
              <span>Automatic clash checks</span>
            </div>
            <div className="flex items-start gap-2 rounded-lg border border-white/8 bg-white/[0.03] p-2.5">
              <CalendarClock className="mt-0.5 h-3.5 w-3.5 shrink-0 text-emerald-300" />
              <span>Custom bell timings</span>
            </div>
            <div className="flex items-start gap-2 rounded-lg border border-white/8 bg-white/[0.03] p-2.5">
              <ShieldCheck className="mt-0.5 h-3.5 w-3.5 shrink-0 text-sky-300" />
              <span>Private school space</span>
            </div>
          </div>
        </div>

        <div className="relative z-10 flex items-center gap-2 text-[12.5px] text-slate-400">
          <ShieldCheck className="h-4 w-4 text-emerald-400" />
          Your school&apos;s schedules and teacher records remain private to your team.
        </div>
      </div>

      {/* Focused Form Panel */}
      <div className="flex flex-col px-4 py-6 sm:px-8 lg:justify-center lg:px-14">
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
  const { login, sessionExpiredNotice, clearSessionExpiredNotice } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [serverError, setServerError] = useState<{
    message: string;
    correlationId?: string | null;
  } | null>(null);

  const from = (location.state as { from?: string } | null)?.from || "/app/dashboard";

  const {
    register,
    handleSubmit,
    setError,
    formState: { errors, isSubmitting },
  } = useForm<LoginValues>({
    resolver: zodResolver(loginSchema),
    defaultValues: { email: "", password: "" },
  });

  async function onSubmit(values: LoginValues) {
    setServerError(null);
    clearSessionExpiredNotice();
    try {
      await login(values);
      navigate(from.startsWith("/app") ? from : "/app/dashboard", { replace: true });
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
  const { register: registerSchool } = useAuth();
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
