import React from "react";
import { ErrorPanel } from "../ui/Feedback";

interface State {
  hasError: boolean;
}

export class ErrorBoundary extends React.Component<{ children: React.ReactNode }, State> {
  state: State = { hasError: false };

  static getDerivedStateFromError(): State {
    return { hasError: true };
  }

  componentDidCatch() {
    // Error details intentionally suppressed from UI; no secrets logged.
  }

  render() {
    if (this.state.hasError) {
      return (
        <div className="mx-auto max-w-xl px-6 py-20">
          <ErrorPanel
            title="Unexpected display error"
            message="A problem occurred while displaying this view. Reload the page to continue safely."
            onRetry={() => window.location.reload()}
          />
        </div>
      );
    }
    return this.props.children;
  }
}
