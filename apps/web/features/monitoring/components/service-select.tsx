import { PageControls } from "@/components/shared/page-controls";
import { Button } from "@/components/ui/button";
import type { ComponentProps } from "react";
import { NativeSelect, NativeSelectOption } from "@/components/ui/native-select";
import type { Service } from "../types/contracts";

export type ServiceOptions = readonly Pick<Service, "id" | "name">[];

export function ServiceSelect({ services, placeholder, ...props }: ComponentProps<typeof NativeSelect> & {
  services?: ServiceOptions;
  placeholder: string;
}) {
  return (
    <NativeSelect {...props} disabled={props.disabled || !services?.length} className="w-full [&_select]:h-10">
      <NativeSelectOption value="">
        {!services ? "Services unavailable" : services.length ? placeholder : "No registered services"}
      </NativeSelectOption>
      {services?.map(({ id, name }) => <NativeSelectOption key={id} value={id}>{name}</NativeSelectOption>)}
    </NativeSelect>
  );
}

export type ServicePaging = {
  page: number;
  hasNext: boolean;
  loading: boolean;
  error: boolean;
  retry: () => void;
  change: (page: number) => void;
};

export function ServicePages({ paging }: { paging?: ServicePaging }) {
  if (!paging) return null;
  if (paging.loading) return <span role="status" className="text-xs text-muted-foreground">Loading services…</span>;
  if (paging.error) return <Button type="button" size="sm" variant="outline" onClick={paging.retry}>Retry services</Button>;
  if (!paging.page && !paging.hasNext) return null;
  return <PageControls label="Service choices" page={paging.page} hasNext={paging.hasNext} onPageChange={paging.change} />;
}
