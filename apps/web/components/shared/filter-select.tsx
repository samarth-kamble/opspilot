"use client";

import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { cn } from "@/lib/utils";

const ALL_VALUE = "__all__";

export type FilterSelectOption = {
  value: string;
  label: string;
};

export function FilterSelect({
  id,
  name,
  value,
  options,
  allLabel = "All",
  disabled,
  className,
  onChange,
}: {
  id: string;
  name?: string;
  value: string;
  options: readonly FilterSelectOption[];
  allLabel?: string;
  disabled?: boolean;
  className?: string;
  onChange: (value: string) => void;
}) {
  const items: FilterSelectOption[] = [{ value: ALL_VALUE, label: allLabel }, ...options];
  const selected = value || ALL_VALUE;

  return (
    <div className={cn("min-w-0", className)}>
      {name && <input type="hidden" name={name} value={value} />}
      <Select
        value={selected}
        disabled={disabled}
        items={items}
        onValueChange={(next) => {
          onChange(!next || next === ALL_VALUE ? "" : next);
        }}
      >
        <SelectTrigger
          id={id}
          className="h-9 w-full rounded-md border-input bg-background px-3 text-sm hover:bg-muted data-[size=default]:h-9 dark:bg-background dark:hover:bg-muted"
        >
          <SelectValue placeholder={allLabel} />
        </SelectTrigger>
        <SelectContent
          align="start"
          sideOffset={6}
          alignItemWithTrigger={false}
          className="rounded-lg border border-border bg-popover p-1 shadow-lg ring-0"
        >
          {items.map((item) => (
            <SelectItem
              key={item.value}
              value={item.value}
              className="min-h-8 cursor-pointer rounded-md pl-2.5 pr-8 text-sm data-highlighted:bg-accent data-highlighted:text-accent-foreground"
            >
              {item.label}
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </div>
  );
}

export function FormSelect({
  id,
  name,
  value,
  options,
  placeholder,
  disabled,
  invalid,
  describedBy,
  className,
  onChange,
}: {
  id: string;
  name?: string;
  value?: string;
  options: readonly FilterSelectOption[];
  placeholder: string;
  disabled?: boolean;
  invalid?: boolean;
  describedBy?: string;
  className?: string;
  onChange: (value: string) => void;
}) {
  return (
    <div className={cn("min-w-0", className)}>
      {name && <input type="hidden" name={name} value={value ?? ""} />}
      <Select
        value={value ? value : null}
        disabled={disabled}
        items={options}
        onValueChange={(next) => onChange(next ?? "")}
      >
        <SelectTrigger
          id={id}
          aria-invalid={invalid || undefined}
          aria-describedby={describedBy}
          className={cn(
            "h-10 w-full rounded-md border-input bg-background px-3 text-sm hover:bg-muted data-[size=default]:h-10 dark:bg-background dark:hover:bg-muted",
            invalid && "border-critical",
          )}
        >
          <SelectValue placeholder={placeholder} />
        </SelectTrigger>
        <SelectContent
          align="start"
          sideOffset={6}
          alignItemWithTrigger={false}
          className="max-h-64 rounded-lg border border-border bg-popover p-1 shadow-lg ring-0"
        >
          {options.map((item) => (
            <SelectItem
              key={item.value}
              value={item.value}
              className="min-h-9 cursor-pointer rounded-md pl-2.5 pr-8 text-sm data-highlighted:bg-accent data-highlighted:text-accent-foreground"
            >
              <span className="truncate">{item.label}</span>
            </SelectItem>
          ))}
        </SelectContent>
      </Select>
    </div>
  );
}
