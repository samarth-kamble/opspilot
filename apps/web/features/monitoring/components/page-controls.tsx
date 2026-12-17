import { ChevronLeft, ChevronRight } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Pagination, PaginationContent, PaginationItem } from "@/components/ui/pagination";

export function PageControls({ page, hasNext, onPageChange, label }: {
  page?: number;
  hasNext?: boolean;
  onPageChange?: (page: number) => void;
  label: string;
}) {
  return (
    <Pagination aria-label={label} className="justify-start sm:justify-end">
      <PaginationContent className="gap-2">
        <PaginationItem>
          <Button type="button" variant="outline" disabled={!onPageChange || page == null || page === 0}
            onClick={() => { if (page != null && page > 0) onPageChange?.(page - 1); }}>
            <ChevronLeft aria-hidden="true" /> Previous
          </Button>
        </PaginationItem>
        {page != null && <PaginationItem className="min-w-16 text-center text-xs text-muted-foreground">
          Page {page + 1}
        </PaginationItem>}
        <PaginationItem>
          <Button type="button" variant="outline" disabled={!onPageChange || page == null || !hasNext}
            onClick={() => { if (page != null && hasNext) onPageChange?.(page + 1); }}>
            Next <ChevronRight aria-hidden="true" />
          </Button>
        </PaginationItem>
      </PaginationContent>
    </Pagination>
  );
}
