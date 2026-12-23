import {
  Activity, Bell, BookOpen, LayoutDashboard, LifeBuoy,
  ScanSearch, Server, Settings, Siren,
} from "lucide-react";

export const workspaceNavigation = [
  {
    label: "Workspace",
    items: [
      { label: "Overview", icon: LayoutDashboard, route: "overview" },
      { label: "Services", icon: Server, route: "services" },
      { label: "Alerts", icon: Bell, route: "alerts" },
      { label: "Incidents", icon: Siren, route: "incidents" },
    ],
  },
  {
    label: "Response",
    items: [
      { label: "Investigations", icon: ScanSearch, route: null },
      { label: "Recovery", icon: LifeBuoy, route: null },
      { label: "Runbooks", icon: BookOpen, route: null },
    ],
  },
  {
    label: "Management",
    items: [
      { label: "Activity", icon: Activity, route: null },
      { label: "Settings", icon: Settings, route: "settings" },
    ],
  },
] as const;
