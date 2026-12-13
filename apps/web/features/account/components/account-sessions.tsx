"use client";

import { SettingsConfirmation, SettingsList, SettingsTable } from "@/components/layouts/settings/settings-controls";
import { Button } from "@/components/ui/button";
import { TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { tokenClaims, useAuthStore } from "@/stores/auth-store";

import { useAccountSessions, useSessionManagement } from "../hooks/use-account-management";

function sessionDevice(userAgent: string | null) {
  if (!userAgent) return "Unknown device";
  if (/Android/i.test(userAgent)) return "Android device";
  if (/iPhone/i.test(userAgent)) return "iPhone";
  if (/iPad/i.test(userAgent)) return "iPad";
  if (/Windows NT/i.test(userAgent)) return "Windows device";
  if (/Macintosh/i.test(userAgent)) return "Mac";
  if (/Linux/i.test(userAgent)) return "Linux device";
  return "Unknown device";
}

function SessionTime({ value }: { value: string }) {
  return <time dateTime={value}>{new Date(value).toLocaleString()}</time>;
}

export function AccountSessions() {
  const query = useAccountSessions();
  const management = useSessionManagement();
  const currentId = useAuthStore((auth) => auth.accessToken ? tokenClaims(auth.accessToken).sid : undefined);
  return (
    <section className="space-y-4" aria-labelledby="account-sessions-heading">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <h2 id="account-sessions-heading" className="text-lg font-semibold">Sessions</h2>
        <SettingsConfirmation action="Log out everywhere" description="All your sessions, including this one, will end."
          disabled={management.isPending} onConfirm={() => management.mutateAsync("all")} destructive />
      </div>
      <SettingsTable>
        <TableHeader><TableRow><TableHead scope="col">Device</TableHead><TableHead scope="col">IP address</TableHead><TableHead scope="col">Signed in</TableHead><TableHead scope="col">Expires</TableHead><TableHead scope="col">Actions</TableHead></TableRow></TableHeader>
        <TableBody>
          <SettingsList state={query.isError ? { status: "error" } : query.data ? { status: "ready", data: query.data } : { status: "loading" }} label="sessions" renderState={(content) => (
            <TableRow><TableCell colSpan={5} className="whitespace-normal py-5">{content}</TableCell></TableRow>
          )}>
            {(sessions) => sessions.length ? sessions.map((session) => (
              <TableRow key={session.id}>
                <TableCell>{sessionDevice(session.userAgent)}{session.id === currentId && <span className="block text-xs text-muted-foreground">Current session</span>}</TableCell>
                <TableCell>{session.ipAddress ?? "Unavailable"}</TableCell><TableCell><SessionTime value={session.createdAt} /></TableCell>
                <TableCell><SessionTime value={session.expiresAt} /></TableCell>
                <TableCell><SettingsConfirmation action="Revoke session"
                  description={session.id === currentId ? "You’ll be signed out on this device." : "This device will be signed out."}
                  disabled={management.isPending} onConfirm={() => management.mutateAsync({ id: session.id, current: session.id === currentId })} destructive /></TableCell>
              </TableRow>
            )) : <TableRow><TableCell colSpan={5} className="py-5 text-muted-foreground">No active sessions to show.</TableCell></TableRow>}
          </SettingsList>
        </TableBody>
      </SettingsTable>
      {query.isError && <Button variant="outline" size="sm" onClick={() => void query.refetch()}>Try again</Button>}
    </section>
  );
}
