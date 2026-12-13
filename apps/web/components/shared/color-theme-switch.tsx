"use client";

import { Moon, Sun } from "lucide-react";
import { useTheme } from "next-themes";
import { cn } from "@/lib/utils";
import { ToggleGroup, ToggleGroupItem } from "@/components/ui/toggle-group";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

const options = [
  { value: "light", label: "Light", icon: Sun },
  { value: "dark", label: "Dark", icon: Moon },
] as const;

export function ColorThemeSwitch({ showLabels = false }: { showLabels?: boolean }) {
  const { resolvedTheme, setTheme } = useTheme();
  return (
    <ToggleGroup
      aria-label="Color theme"
      spacing={0.5}
      value={resolvedTheme ? [resolvedTheme] : []}
      onValueChange={([next]) => { if (next) setTheme(next); }}
      className={cn("shrink-0 rounded-lg border border-border bg-muted/60 p-0.5", showLabels ? "h-12" : "h-8")}
    >
      {options.map(({ value, label, icon: Icon }) => (
        <Tooltip key={value}>
          <TooltipTrigger render={
            <ToggleGroupItem
              value={value}
              aria-label={label}
              className={cn(
                "min-w-0 rounded-md text-muted-foreground aria-pressed:bg-background aria-pressed:text-primary aria-pressed:shadow-sm aria-pressed:ring-1 aria-pressed:ring-border",
                showLabels ? "h-10 gap-2 px-3" : "size-6 px-0",
              )}
            />
          }>
            <Icon className="size-4" aria-hidden="true" />
            {showLabels && label}
          </TooltipTrigger>
          {!showLabels && <TooltipContent side="bottom">{label}</TooltipContent>}
        </Tooltip>
      ))}
    </ToggleGroup>
  );
}
