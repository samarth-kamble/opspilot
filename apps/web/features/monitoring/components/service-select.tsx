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
