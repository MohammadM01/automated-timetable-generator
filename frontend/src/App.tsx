import { Suspense, lazy } from "react";
import { Navigate, Route, Routes } from "react-router-dom";
import { QueryClient, QueryClientProvider } from "@tanstack/react-query";
import { MotionConfig } from "motion/react";
import { ThemeProvider } from "./app/providers/ThemeProvider";
import { ToastProvider } from "./components/ui/Feedback";
import { ErrorBoundary } from "./components/shared/ErrorBoundary";
import { BrandLogo } from "./components/shared/BrandLogo";
import { AuthProvider } from "./features/auth/AuthProvider";
import { ProtectedRoute } from "./features/auth/ProtectedRoute";
import { AppShell } from "./app/layouts/AppShell";
import LandingPage from "./features/landing/LandingPage";

const LoginPage = lazy(() =>
  import("./features/auth/AuthPages").then((m) => ({ default: m.LoginPage }))
);
const RegisterPage = lazy(() =>
  import("./features/auth/AuthPages").then((m) => ({ default: m.RegisterPage }))
);

const DemoPage = lazy(() => import("./features/demo/DemoPage"));
const DashboardPage = lazy(() => import("./features/dashboard/DashboardPage"));
const SchoolSettingsPage = lazy(() => import("./features/school/SchoolSettingsPage"));
const DataManagementPage = lazy(() => import("./features/data-management/DataManagementPage"));
const CalendarPage = lazy(() => import("./features/calendar/CalendarPage"));
const TeacherDirectoryPage = lazy(() => import("./features/teachers/TeacherDirectoryPage"));
const TeacherCreatePage = lazy(() => import("./features/teachers/TeacherCreatePage"));
const TeacherDetailPage = lazy(() => import("./features/teachers/TeacherDetailPage"));
const ClassesPage = lazy(() => import("./features/classes/ClassesPage"));
const SubjectsPage = lazy(() => import("./features/subjects/SubjectsPage"));
const CurriculumPage = lazy(() => import("./features/curriculum/CurriculumPage"));
const ImportPage = lazy(() => import("./features/import/ImportPage"));
const AssignmentsPage = lazy(() => import("./features/assignments/AssignmentsPage"));
const RulesPage = lazy(() => import("./features/rules/RulesPage"));
const LockedLessonsPage = lazy(() => import("./features/locked-lessons/LockedLessonsPage"));
const GeneratePage = lazy(() => import("./features/generation/GeneratePage"));
const JobDetailPage = lazy(() => import("./features/generation/JobDetailPage"));
const TimetablesPage = lazy(() => import("./features/my-timetables/TimetablesPage"));
const TimetableEditorPage = lazy(() => import("./features/my-timetables/TimetableEditorPage"));
const ReportsPage = lazy(() => import("./features/reports/ReportsPage"));
const RoomsPage = lazy(() => import("./features/rooms/RoomsPage"));
const SubstitutionsPage = lazy(() => import("./features/substitutions/SubstitutionsPage"));

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 30_000,
      // Safe GET retries are handled centrally inside the Axios client interceptor
      // (bounded exponential backoff + jitter) to avoid duplicate stacked retry layers.
      retry: false,
      refetchOnWindowFocus: false,
    },
  },
});

function RouteFallback() {
  return (
    <div className="flex min-h-[50vh] flex-col items-center justify-center gap-3">
      <BrandLogo />
      <p className="text-[13px] text-[var(--ism-text-secondary)]">Loading…</p>
    </div>
  );
}

export function App() {
  const isDemoMode = import.meta.env.MODE === "demo";
  return (
    <ErrorBoundary>
      <ThemeProvider>
        <MotionConfig reducedMotion="user">
          <QueryClientProvider client={queryClient}>
            <ToastProvider>
              {isDemoMode ? (
                <Suspense fallback={<RouteFallback />}>
                  <Routes>
                    <Route path="/" element={<LandingPage />} />
                    <Route path="/demo" element={<DemoPage />} />
                    <Route path="/login" element={<Navigate to="/demo" replace />} />
                    <Route path="/register" element={<Navigate to="/demo" replace />} />
                    <Route path="/app/*" element={<Navigate to="/demo" replace />} />
                    <Route path="*" element={<Navigate to="/" replace />} />
                  </Routes>
                </Suspense>
              ) : (
                <AuthProvider>
                  <Suspense fallback={<RouteFallback />}>
                    <Routes>
                    <Route path="/" element={<LandingPage />} />
                    <Route path="/demo" element={<DemoPage />} />
                    <Route path="/login" element={<LoginPage />} />
                    <Route path="/register" element={<RegisterPage />} />
                    <Route
                      path="/app"
                      element={
                        <ProtectedRoute>
                          <AppShell />
                        </ProtectedRoute>
                      }
                    >
                      <Route index element={<Navigate to="dashboard" replace />} />
                      <Route path="dashboard" element={<DashboardPage />} />
                      <Route path="school-settings" element={<SchoolSettingsPage />} />
                      <Route path="settings/data-management" element={<DataManagementPage />} />
                      <Route path="calendar" element={<CalendarPage />} />
                      <Route path="teachers" element={<TeacherDirectoryPage />} />
                      <Route path="teachers/new" element={<TeacherCreatePage />} />
                      <Route path="teachers/principal" element={<TeacherDetailPage principalMode />} />
                      <Route path="teachers/:teacherId" element={<TeacherDetailPage />} />
                      <Route path="classes" element={<ClassesPage />} />
                      <Route path="subjects" element={<SubjectsPage />} />
                      <Route path="curriculum" element={<CurriculumPage />} />
                      <Route path="rooms" element={<RoomsPage />} />
                      <Route path="import" element={<ImportPage />} />
                      <Route path="assignments" element={<AssignmentsPage />} />
                      <Route path="rules" element={<RulesPage />} />
                      <Route path="locked-lessons" element={<LockedLessonsPage />} />
                      <Route path="generate" element={<GeneratePage />} />
                      <Route path="generate/jobs/:jobId" element={<JobDetailPage />} />
                      <Route path="timetables" element={<TimetablesPage />} />
                      <Route path="timetables/published" element={<TimetableEditorPage publishedMode />} />
                      <Route path="timetables/:versionId" element={<TimetableEditorPage />} />
                      <Route path="substitutions" element={<SubstitutionsPage />} />
                      <Route path="reports" element={<ReportsPage />} />
                    </Route>
                      <Route path="*" element={<Navigate to="/" replace />} />
                    </Routes>
                  </Suspense>
                </AuthProvider>
              )}
            </ToastProvider>
          </QueryClientProvider>
        </MotionConfig>
      </ThemeProvider>
    </ErrorBoundary>
  );
}
