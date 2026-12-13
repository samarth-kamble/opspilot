"use client";

import type { ComponentProps } from "react";
import { DialogContent, DialogFooter, DialogHeader } from "@/components/ui/dialog";

export const settingsFieldHeights = "[&_[data-slot=input]]:min-h-11 [&_[data-slot=select-trigger]]:min-h-11";
export const settingsDialogFrame = "max-h-[calc(100dvh-2rem)] gap-6 overflow-y-auto overscroll-contain border border-border p-5 shadow-lg ring-0 sm:p-6 " + settingsFieldHeights;
export const settingsDialogActions = "mx-0 mb-0 mt-1 gap-3 rounded-none border-border bg-transparent p-0 pt-4 [&>*]:min-h-10 [&>*]:px-4";

export function SettingsDialogContent(props: ComponentProps<typeof DialogContent>) {
  return <DialogContent {...props} className={settingsDialogFrame + " sm:max-w-lg [&>[data-slot=dialog-close]]:top-4 [&>[data-slot=dialog-close]]:right-4 [&>[data-slot=dialog-close]]:size-8"} />;
}

export function SettingsDialogHeader(props: ComponentProps<typeof DialogHeader>) {
  return <DialogHeader {...props} className="gap-2 border-b border-border pr-9 pb-4 [&_[data-slot=dialog-title]]:leading-6 [&_[data-slot=dialog-description]]:leading-relaxed" />;
}

export function SettingsDialogFooter(props: ComponentProps<typeof DialogFooter>) {
  return <DialogFooter {...props} className={settingsDialogActions} />;
}
