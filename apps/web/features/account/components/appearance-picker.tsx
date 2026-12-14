"use client";

import { Check } from "lucide-react";
import { useTheme } from "next-themes";
import { useId, useSyncExternalStore } from "react";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";

const options = [
  { value: "light", label: "Light" },
  { value: "dark", label: "Dark" },
  { value: "system", label: "System" },
] as const;

function ThemePreview({ tone }: { tone: "light" | "dark" }) {
  return (
    <span className={`theme-preview-${tone} relative min-w-0 flex-1 overflow-hidden bg-muted text-foreground`}>
      <span className="absolute start-[18%] -end-px bottom-0 top-[26%] rounded-ss-lg border-s border-t border-border bg-background p-[10%] text-lg font-semibold leading-none tracking-tight sm:text-2xl">
        Aa
      </span>
    </span>
  );
}

const subscribe = () => () => {};

export function AppearancePicker() {
  const { theme, setTheme } = useTheme();
  const labelId = useId();
  const mounted = useSyncExternalStore(subscribe, () => true, () => false);

  return (
    <RadioGroup
      aria-label="Color theme"
      value={mounted ? theme ?? "system" : ""}
      onValueChange={(value) => { if (options.some((option) => option.value === value)) setTheme(value); }}
      className="grid max-w-xl grid-cols-3 gap-2 sm:gap-4"
    >
      {options.map(({ value, label }) => (
        <div key={value} className="relative min-w-0 space-y-2">
          <RadioGroupItem
            value={value}
            aria-labelledby={`${labelId}-${value}`}
            className="absolute inset-0 z-10 size-full cursor-pointer rounded-lg border-0 bg-transparent! focus-visible:ring-0 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring after:hidden [&>[data-slot=radio-group-indicator]]:hidden"
          />
          <span aria-hidden="true" className="relative flex aspect-[4/3] overflow-hidden rounded-lg border border-border shadow-xs peer-hover:border-ring/50 peer-data-checked:border-ring peer-data-checked:ring-1 peer-data-checked:ring-ring">
            {value === "system" ? <><ThemePreview tone="dark" /><ThemePreview tone="light" /></> : <ThemePreview tone={value} />}
            {mounted && (theme ?? "system") === value && (
              <span className="absolute right-2 bottom-2 grid size-5 place-items-center rounded-full bg-primary text-primary-foreground sm:size-6">
                <Check className="size-3.5 sm:size-4" />
              </span>
            )}
          </span>
          <span id={`${labelId}-${value}`} className="block px-0.5 text-sm font-medium text-muted-foreground peer-data-checked:text-foreground">{label}</span>
        </div>
      ))}
    </RadioGroup>
  );
}
