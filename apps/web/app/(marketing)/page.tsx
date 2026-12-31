import type { Metadata } from "next";
import { LandingPage } from "@/features/marketing/landing-page";

const description = "Monitor distributed services, detect outages, and coordinate incident response in OpsPilot.";

export const metadata: Metadata = {
  title: "The Incident Control Room",
  description,
  openGraph: {
    title: "OpsPilot | The Incident Control Room",
    description,
    siteName: "OpsPilot",
    type: "website",
  },
};

export default function Home() {
  return <LandingPage />;
}
