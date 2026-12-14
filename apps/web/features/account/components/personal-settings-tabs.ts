import { Monitor, Shield, UserRound } from "lucide-react";
import { accountSettingsLinks } from "../routes";

const icons = { account: UserRound, security: Shield, sessions: Monitor };

export const personalSettingsTabs = accountSettingsLinks.map((tab) => ({
  ...tab,
  icon: icons[tab.section],
}));
