import { useState } from "react";
import { Download, FileSpreadsheet } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { useToast } from "../../components/ui/Feedback";
import { importApi, type ImportScope } from "./importApi";
import { ImportWizardDialog } from "./ImportWizardDialog";

interface ExcelActionsBarProps {
  scope: ImportScope | "ROOMS";
  title: string;
  description: string;
  schoolId: string;
  academicYearId?: string;
  requiresAcademicYear?: boolean;
  onImportClick?: () => void;
  onImported?: () => void;
}

export function ExcelActionsBar({
  scope,
  title,
  description,
  schoolId,
  academicYearId,
  requiresAcademicYear = false,
  onImportClick,
  onImported,
}: ExcelActionsBarProps) {
  const { notify } = useToast();
  const [open, setOpen] = useState(false);
  const [exporting, setExporting] = useState(false);

  const handleExport = async () => {
    setExporting(true);
    try {
      if (scope === "ROOMS") {
        await importApi.exportRoomsExcel(academicYearId);
      } else {
        await importApi.exportModuleExcel(scope, academicYearId);
      }
      notify({ tone: "success", title: "Excel export downloaded." });
    } catch {
      notify({ tone: "danger", title: "Could not export Excel file." });
    } finally {
      setExporting(false);
    }
  };

  return (
    <>
      <Button
        variant="outline"
        size="sm"
        onClick={() => (onImportClick ? onImportClick() : setOpen(true))}
      >
        <FileSpreadsheet className="h-3.5 w-3.5" /> Import Excel
      </Button>
      <Button
        variant="outline"
        size="sm"
        loading={exporting}
        onClick={() => void handleExport()}
      >
        <Download className="h-3.5 w-3.5" /> Export Excel
      </Button>
      {scope !== "ROOMS" && !onImportClick && (
        <ImportWizardDialog
          open={open}
          onClose={() => setOpen(false)}
          scope={scope}
          title={title}
          description={description}
          schoolId={schoolId}
          academicYearId={academicYearId}
          requiresAcademicYear={requiresAcademicYear}
          onImported={onImported}
        />
      )}
    </>
  );
}
