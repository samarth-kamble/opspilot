"use client";

import { useState } from "react";
import { CalendarDays, X } from "lucide-react";
import { Button } from "@/components/ui/button";
import { Calendar } from "@/components/ui/calendar";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { cn } from "@/lib/utils";

const displayFormat = new Intl.DateTimeFormat("en-GB", {
  day: "2-digit",
  month: "short",
  year: "numeric",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
  timeZone: "UTC",
});

const hours = Array.from({ length: 24 }, (_, index) => String(index).padStart(2, "0"));
const minutes = Array.from({ length: 60 }, (_, index) => String(index).padStart(2, "0"));

function pad(value: number) {
  return String(value).padStart(2, "0");
}

function parseValue(value: string): { date: Date; hour: string; minute: string } | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})T(\d{2}):(\d{2})$/.exec(value);
  if (!match) return null;
  const [, year, month, day, hour, minute] = match;
  const y = Number(year);
  const m = Number(month);
  const d = Number(day);
  const hh = Number(hour);
  const mm = Number(minute);
  const check = new Date(Date.UTC(y, m - 1, d, hh, mm));
  if (
    check.getUTCFullYear() !== y ||
    check.getUTCMonth() !== m - 1 ||
    check.getUTCDate() !== d ||
    check.getUTCHours() !== hh ||
    check.getUTCMinutes() !== mm
  ) {
    return null;
  }
  // Construct a local calendar date matching the UTC year/month/day so DayPicker never shifts days.
  return { date: new Date(y, m - 1, d), hour, minute };
}

function formatIsoMinute(date: Date, hour: string, minute: string) {
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())}T${hour}:${minute}`;
}

function formatDisplay(value: string) {
  const parsed = parseValue(value);
  if (!parsed) return "";
  const utc = new Date(`${value}:00Z`);
  return `${displayFormat.format(utc)} UTC`;
}

export function UtcDateTimePicker({
  id,
  name,
  value,
  onChange,
  placeholder = "Select date & time",
  invalid,
  describedBy,
  className,
}: {
  id: string;
  name?: string;
  value: string;
  onChange: (value: string) => void;
  placeholder?: string;
  invalid?: boolean;
  describedBy?: string;
  className?: string;
}) {
  const [open, setOpen] = useState(false);
  const parsed = parseValue(value);
  const display = formatDisplay(value);
  const currentHour = parsed?.hour ?? "00";
  const currentMinute = parsed?.minute ?? "00";

  function handleSelectDate(selected: Date | undefined) {
    if (!selected) {
      onChange("");
      return;
    }
    onChange(formatIsoMinute(selected, currentHour, currentMinute));
  }

  function updateTime(nextHour: string, nextMinute: string) {
    if (parsed) {
      onChange(formatIsoMinute(parsed.date, nextHour, nextMinute));
    } else {
      const now = new Date();
      const todayUtc = new Date(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
      onChange(formatIsoMinute(todayUtc, nextHour, nextMinute));
    }
  }

  function handleNow() {
    const now = new Date();
    const todayUtc = new Date(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate());
    onChange(formatIsoMinute(todayUtc, pad(now.getUTCHours()), pad(now.getUTCMinutes())));
  }

  return (
    <div className={cn("relative min-w-0", className)}>
      {name && <input type="hidden" name={name} value={value} />}
      <Popover open={open} onOpenChange={setOpen}>
        <PopoverTrigger
          render={
            <Button
              id={id}
              type="button"
              variant="outline"
              aria-invalid={invalid || undefined}
              aria-describedby={describedBy}
              className={cn(
                "h-9 w-full justify-start gap-2 rounded-md border-input bg-background px-3 text-left text-sm font-normal hover:bg-muted",
                !display && "text-muted-foreground",
                value && "pr-8",
                invalid && "border-critical",
              )}
            />
          }
        >
          <CalendarDays aria-hidden="true" className="size-4 shrink-0 text-muted-foreground" />
          <span className="truncate tabular-nums">{display || placeholder}</span>
        </PopoverTrigger>
        <PopoverContent
          align="start"
          sideOffset={6}
          className="w-[19rem] gap-0 rounded-lg border border-border bg-popover p-0 shadow-lg ring-0"
        >
          <Calendar
            mode="single"
            selected={parsed?.date}
            defaultMonth={parsed?.date}
            onSelect={handleSelectDate}
            className="w-full p-3 [--cell-size:--spacing(9)]"
            classNames={{ root: "w-full" }}
          />
          <div className="space-y-3 border-t border-border p-3">
            <div className="flex items-center justify-between gap-3">
              <label htmlFor={`${id}-hour`} className="text-xs font-medium text-muted-foreground">
                Time (UTC)
              </label>
              <div className="flex items-center gap-1.5">
                <Select
                  value={currentHour}
                  onValueChange={(next) => { if (next) updateTime(next, currentMinute); }}
                >
                  <SelectTrigger
                    id={`${id}-hour`}
                    aria-label="Hour (UTC)"
                    className="h-8 w-[4.25rem] rounded-md border-input bg-background px-2 font-mono text-xs tabular-nums hover:bg-muted data-[size=default]:h-8 dark:bg-background dark:hover:bg-muted"
                  >
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent
                    align="start"
                    sideOffset={4}
                    alignItemWithTrigger={false}
                    className="max-h-52 w-[4.75rem] min-w-0 rounded-lg border border-border bg-popover p-1 shadow-lg ring-0"
                  >
                    {hours.map((hour) => (
                      <SelectItem
                        key={hour}
                        value={hour}
                        className="min-h-7 cursor-pointer rounded-md pl-2 pr-7 font-mono text-xs tabular-nums data-highlighted:bg-accent data-highlighted:text-accent-foreground"
                      >
                        {hour}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
                <span aria-hidden="true" className="font-mono text-xs text-muted-foreground">:</span>
                <Select
                  value={currentMinute}
                  onValueChange={(next) => { if (next) updateTime(currentHour, next); }}
                >
                  <SelectTrigger
                    id={`${id}-minute`}
                    aria-label="Minute (UTC)"
                    className="h-8 w-[4.25rem] rounded-md border-input bg-background px-2 font-mono text-xs tabular-nums hover:bg-muted data-[size=default]:h-8 dark:bg-background dark:hover:bg-muted"
                  >
                    <SelectValue />
                  </SelectTrigger>
                  <SelectContent
                    align="end"
                    sideOffset={4}
                    alignItemWithTrigger={false}
                    className="max-h-52 w-[4.75rem] min-w-0 rounded-lg border border-border bg-popover p-1 shadow-lg ring-0"
                  >
                    {minutes.map((minute) => (
                      <SelectItem
                        key={minute}
                        value={minute}
                        className="min-h-7 cursor-pointer rounded-md pl-2 pr-7 font-mono text-xs tabular-nums data-highlighted:bg-accent data-highlighted:text-accent-foreground"
                      >
                        {minute}
                      </SelectItem>
                    ))}
                  </SelectContent>
                </Select>
              </div>
            </div>
            <div className="flex items-center justify-between gap-2">
              <div className="flex items-center gap-1">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  className="h-7 px-2 text-xs"
                  onClick={handleNow}
                >
                  Now (UTC)
                </Button>
                {value && (
                  <Button
                    type="button"
                    variant="ghost"
                    size="sm"
                    className="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
                    onClick={() => {
                      onChange("");
                      setOpen(false);
                    }}
                  >
                    Clear
                  </Button>
                )}
              </div>
              <Button
                type="button"
                size="sm"
                className="h-7 px-3 text-xs"
                onClick={() => setOpen(false)}
              >
                Done
              </Button>
            </div>
          </div>
        </PopoverContent>
      </Popover>
      {value && (
        <button
          type="button"
          onClick={() => onChange("")}
          aria-label="Clear date and time"
          className="absolute top-1/2 right-2 -translate-y-1/2 rounded-sm p-0.5 text-muted-foreground transition-colors hover:bg-muted hover:text-foreground focus-visible:outline-2 focus-visible:outline-ring"
        >
          <X aria-hidden="true" className="size-3.5" />
        </button>
      )}
    </div>
  );
}
