# OpsPilot frontend architecture and design system

## Scope and implementation

OP-05.8.1 establishes tokens, Geist typography and light/dark/system theming.
OP-05.8.2 introduces the six authentication screens and shared shell; OP-05.8.3
connects them to Gateway authentication. The existing root starter stays unchanged.
OP-05.8.4 connects organization onboarding and invitations. OP-05.8.5 adds the
workspace shell and Overview. Operational views and data tables remain planned.
OP-05.8.6 adds workspace and personal settings screens and connects management
actions through the Gateway.
Use the existing green owl identity from OpsPilot Architecture Overview.png,
rendered by OwlMark between Ops and Pilot; do not substitute generic icons.

## Folder conventions

Keep `app/` at the application root, not `src/app/`. The existing `@/*` alias maps
to `apps/web/*`; keep shadcn aliases in `components.json` consistent. This is the
target structure; create folders only when actual code needs them:

```text
apps/web/
├── app/
│   ├── layout.tsx               # Server root layout, fonts and provider boundary
│   ├── globals.css              # Tailwind v4 theme and semantic tokens
│   ├── (marketing)/             # Future public product routes
│   ├── (auth)/                  # Future authentication routes
│   ├── (onboarding)/            # Future onboarding routes
│   ├── (workspace)/             # Future tenant-scoped application routes
│   └── (account)/               # Future user account routes
├── components/
│   ├── ui/                     # Existing official shadcn primitives
│   ├── shared/                 # Reusable application compositions
│   ├── layouts/                # Shared layout compositions
│   └── brand/                  # Approved brand assets/components, when supplied
├── features/<feature>/
│   ├── components/             # UI used only by this feature
│   ├── api/                    # Feature contracts and API functions
│   ├── hooks/                  # Feature hooks and query/mutation hooks
│   ├── schemas/                # Feature validation schemas
│   └── types/                  # Feature types
├── stores/                     # Minimal global Zustand client state
├── providers/                  # Theme/tooltip now; future providers when needed
├── lib/                        # Shared utilities and future HTTP infrastructure
├── hooks/                      # Genuinely reusable hooks
├── config/                     # Validated application configuration
└── types/                      # Truly shared types
```

Route groups do not change URL paths. Add their nested layouts with real routes;
do not scaffold empty groups, duplicate route URLs or placeholder pages. Keep one
root layout. Routes are thin compositions; business logic belongs to its feature.
Server Components are the default. Add a Client Component boundary only for state,
events, browser APIs or a library that requires it. Passing server-rendered children
through AppProviders does not make the entire application a Client Component.
Use App Router loading/error/not-found boundaries, streaming and nested layouts
when their behavior is needed. Do not create a duplicate Next.js authentication
backend or bypass Identity with a separate auth implementation.

Feature-only components stay within the feature. Promote reusable compositions to
`components/shared`, shared shells to `components/layouts`, and approved branding
to `components/brand`. Shared code must not import feature implementations.
Do not create generic factories, barrel files or empty subpackages without a need.

## Component and dependency policy

Use official shadcn primitives wherever available. Check `components/ui` first;
the current base-nova components use Base UI. Preserve that implementation, public
props, keyboard behavior, aliases and existing customizations. Install a missing
primitive with the official CLI from `apps/web`: `pnpm exec shadcn add <component>`.
Review the diff; do not overwrite customized files without a specific reason.
Never recreate an available primitive with raw HTML or a parallel component system.
Compose application components from the primitives. Use the existing Lucide icons,
generally `size-4` (16px); icon-only actions require accessible names.

Preserve the existing Next.js, React, TypeScript, Tailwind, shadcn and pnpm versions.
Install only dependencies required by the current milestone. `next-themes` provides the theme foundation. Authentication uses the six approved
packages listed below; avoid unrelated dependencies. Keep one root pnpm workspace lockfile. Inspect
existing dependencies before adding any framework or component package.

## Theme and visual language

`app/globals.css` is the Tailwind v4 source of truth. `@theme inline` maps all shadcn
and status variables to utilities. Never add a redundant Tailwind v3 config.
`components.json` uses Zinc for future CLI generation; base-nova remains unchanged.
Use Geist Sans and Geist Mono through `next/font`; fonts are configured once in the
root layout. Keep `--font-sans` and `--font-heading` mapped to `--font-geist-sans`,
not a self-referencing variable. Mono is for code and identifiers.

| Token                 | Light             | Dark              |
| --------------------- | ----------------- | ----------------- |
| background            | #FFFFFF           | #09090B           |
| foreground            | #18181B           | #FAFAFA           |
| primary               | #15803D           | #4ADE80           |
| primary-foreground    | #FFFFFF           | #052E16           |
| secondary/muted       | #F4F4F5           | #27272A           |
| muted-foreground      | #71717A           | #A1A1AA           |
| border/input          | #E4E4E7           | #27272A           |
| sidebar               | #FAFAFA           | #111113           |
| destructive           | #DC2626           | #F87171           |
| success / foreground  | #15803D / #FFFFFF | #4ADE80 / #052E16 |
| warning / foreground  | #854D0E / #FFFFFF | #FACC15 / #422006 |
| info / foreground     | #1D4ED8 / #FFFFFF | #60A5FA / #172554 |
| critical / foreground | #B91C1C / #FFFFFF | #F87171 / #450A0A |

Card, popover, accent, ring, destructive foreground, sidebar and chart variables
complete the theme in CSS. Green is restrained: primary actions, selected context
and success. Warning, info and critical colors convey real status, not decoration.
Pair `bg-success` with `text-success-foreground`, and likewise for other statuses.
Always include text or an icon/accessible label; color alone is not a status.

Component colors use semantic classes: `bg-background`, `bg-card`, `text-foreground`,
`bg-primary`, `text-primary-foreground`, `border-border`, `text-muted-foreground`,
`bg-overlay/10`. Do not embed hex/RGB literals, palette utilities such as `bg-zinc-50`,
inline color values or dark-only color overrides in application components. Values
belong in theme tokens. Chart data must reference semantic/chart tokens; existing
Recharts selectors matching library-generated colors are selectors, not a new palette.

Check actual color pairs, not just individual tokens. Standard text needs WCAG AA
4.5:1 contrast; large text and meaningful graphics need 3:1. Light muted foreground
on white is 4.83:1, but on secondary/muted it is only 4.40:1. Use
`text-muted-surface-foreground` (#52525B light, #A1A1AA dark) or `text-foreground`
for small text on those surfaces. Do not assume translucent status backgrounds or
opacity-based hover states preserve contrast. Destructive buttons/badges use their
solid paired foreground token. Primary hovers use `bg-primary-hover` rather than
fading the background beneath a light label. Subtle borders are not the sole indication of an
interactive control: provide labels and visible keyboard focus. A 2px full-strength
semantic ring with offset supplies focus feedback. Test real composed controls
and charts for contrast and accessible interaction when screens are implemented.

Spacing uses Tailwind's 4px base scale. Prefer 4/8/12/16/24/32px layout rhythm;
small optical adjustments inside existing primitives need not trigger a rewrite.
Button corners are 6px (`rounded-md`, including carousel navigation); cards are
8px (existing `rounded-xl` maps to the 8px card radius). Avoid pill buttons and
large radii; native round avatars, radio dots, switches and progress tracks are
functional exceptions, not permission to round rectangular actions into pills.
Use subtle borders, minimal shadows, ordinary body sizes and clear hierarchy.

AppProviders uses next-themes with class-based light/dark themes, default `system`,
system updates and color-scheme support. Its pre-hydration script sets the root
class; hydration-warning suppression is scoped to `html` only. The picker in Account settings uses
`useTheme().setTheme('light' | 'dark' | 'system')` and shows the saved choice after hydration. Only the non-sensitive theme preference persists under
`opspilot-theme`; it is unrelated to authentication state.
See the [next-themes App Router guidance](https://github.com/pacocoursey/next-themes#with-app).

Transitions must communicate interaction or state changes, not decorate navigation.
Theme changes disable transitions. The global reduced-motion media query suppresses
animations/transitions and smooth scrolling. Loading states still need meaningful
text; do not rely on a moving spinner alone.

## Permanent visual and content rules

- No purple gradients or decorative gradients.
- No pill-shaped buttons or excessive border radii.
- No fake reviews, metrics, customers or testimonials.
- No vague hero headlines, generic AI copy or excessive em dashes.
- No emoji icons.
- No excessive scroll animations or cursor animations.
- No unsolicited “Made with AI” branding.
- No AI-generated decorative photography or fake product screenshots.
- No excessive glassmorphism, glows, floating blobs or decorative shapes.
- No unnecessary cards, nested cards or bento layouts.
- No oversized typography without purpose or unnecessary badges.
- No fabricated product capabilities; distinguish implemented features from plans.
- Maintain consistent spacing, typography and visual hierarchy.
- Support responsive layouts, keyboard navigation and reduced motion.
- Provide meaningful loading, empty, error and disabled states; name the action or
  resource involved, explain recoverable failures and keep disabled behavior clear.

Approved design workflow: Claude Frontend Design for initial UI creation,
Impeccable for design refinement, and Unslop for focused visual audits. Use skills
selectively and only when available. These skills are not available in this
session; do not invent invocations or install substitutes. A tool does not override
this document, accessibility requirements or the requested scope.

## API and state architecture

| Tool                  | Responsibility                                                    |
| --------------------- | ----------------------------------------------------------------- |
| Axios                 | One centralized HTTP client in `lib`, with feature API functions  |
| TanStack Query        | Server state, mutations, invalidation and query lifecycle         |
| Zustand               | Minimal global client state only; never duplicate the query cache |
| React Hook Form + Zod | Form state and shared input validation contracts                  |
| TanStack Table        | Data tables composed with existing shadcn primitives              |
| Sonner                | Notifications with actionable, accessible messages                |
| Vitest + Playwright   | Focused unit/component checks and browser workflows               |

Axios, TanStack Query, Zustand, React Hook Form, Zod and the Zod resolver are
integrated in OP-05.8.3. Table, Vitest and Playwright remain planned; do
not install them until needed. Focused auth tests currently use Node’s built-in
runner and the installed TypeScript compiler, with no additional test framework.

## Notifications

- Mount one shadcn Sonner toaster in the application providers. Use bottom-right
  positioning, the active theme’s semantic popover colors, the 8px radius token
  and four seconds for confirmations.
- Confirm meaningful actions after the API succeeds. Show one confirmation per
  action. Guard duplicate submissions and use stable toast IDs without secrets.
  After a workspace has been created, retrying activation must not repeat the
  creation notification.
- Keep form validation, sign-in failures and other actionable errors inline.
  Sign-in, logout, workspace switching, session restoration and background token
  refresh run without toasts.
- Use concise, natural messages with no emoji, jargon, unnecessary descriptions
  or sensitive data.

All backend traffic must use API Gateway, locally `http://localhost:8080`, including
OAuth browser navigation. Do not call Identity :8081 or other microservices from
the frontend. Keep access tokens only in memory and refresh tokens only in HttpOnly
cookies. Never put auth tokens in localStorage, sessionStorage, persisted Zustand
stores, URLs or logs. Browser preference persistence must never be reused for auth.

The Axios clients in `lib/api` use the Gateway URL and credentialed cookies.
Cookie operations add JSON and X-OpsPilot-CSRF:1. Browser-controlled Origin and
Cookie headers must never be set by application code. Protected reads can retry
once after successful refresh; mutations are never automatically replayed. Public
and refresh requests use a separate client with no refresh interceptor.

Use TanStack Query for server state/mutations and the non-persistent Zustand store
only for the current user, access credential, expiry and display/cache organization
context. Server authorization is authoritative. Clear private query state when the
user, tenant or role changes and on sign-out; do not reuse cross-tenant caches.

## Validation workflow

From `apps/web`: `pnpm lint`, `pnpm exec tsc --noEmit`, then `pnpm build`.
Inspect token mappings and pairwise contrast for both themes. Review
`git diff --check` at the root. Type checks/builds do not prove browser hydration,
screen-reader behavior or accessibility of future screens; verify those with
real composed UI when it exists. Do not add test frameworks for token-only changes.

## Authentication UI (OP-05.8.2)

The six implemented routes are `/login`, `/register`, `/forgot-password`,
`/reset-password`, `/verify-email` and `/oauth/callback`. All share one `(auth)`
layout with persistent branding, header/footer positions and compact centered
forms. The technical panel is hidden below the lg breakpoint. Its original SVG
is a conceptual topology, not telemetry, a logo or a product screenshot. Brand
identity uses the existing green owl design, rendered as a semantic SVG between
Ops and Pilot; do not substitute a generic icon.

The supplied 19.44-second reference was inspected through Video Understanding,
including dense samples of the login/signup transition around 1.25–1.58 seconds.
It shows a brief crossfade and vertical recentering. The shared shell stays mounted.
The form uses one short CSS entry animation on route changes. Reduced motion
disables the animation. Keyboard navigation and browser back/forward retain normal
Next behavior;
full browser interaction remains to be verified where automation is available.

These screens now use actual API results. Preview selectors and mock-success
controls were removed in OP-05.8.3. Verification uses email links, never OTP.
Sensitive link fragments are removed immediately on browser subscription and held
only in memory until consumed. Reset/verification links and OAuth exchange codes
are never moved into query parameters, logs or persistent storage.

## Authentication integration (OP-05.8.3)

Use `lib/api` for Axios configuration/interceptors/sanitized ProblemDetail errors,
`lib/auth` for coordination/link/navigation/cache utilities, `stores/auth-store.ts`
for memory-only authentication state, and `providers` for Query/auth initialization.
Feature API functions, mutations, schemas and contracts live under `features/auth`.
Form submissions use React Hook Form and Zod; disable duplicate submissions and
announce field failures without logging values. No Next.js auth backend is added.

Copy `apps/web/.env.example` to `apps/web/.env.local` for public build configuration:
`NEXT_PUBLIC_API_URL` defaults to http://localhost:8080 and
`NEXT_PUBLIC_API_TIMEOUT_MS` defaults to 15000. Google/GitHub buttons require the
matching `NEXT_PUBLIC_GOOGLE_OAUTH_ENABLED` / `NEXT_PUBLIC_GITHUB_OAUTH_ENABLED`
flag. Default both to false; mirror the configured backend provider enablement.
There is no provider-discovery API. Keep client secrets in Identity, never NEXT_PUBLIC
variables. OAuth uses browser navigation to Gateway authorize endpoints, preserving
binding cookies, then one-use fragment-code exchange with cookie/CSRF protection.
Client callback support is for login, not account-link/reauthentication management.

Use localhost consistently for frontend and Gateway in local development. Keep
backend credentialed CORS allowlists aligned with the frontend origin and the
frontend callback configured as http://localhost:3000/oauth/callback. Identity's
local callbacks remain http://localhost:8080/api/v1/auth/oauth/{google|github}/callback.
Deployed origins must be same-site for the existing Strict refresh-cookie policy.
The backend alone controls HttpOnly/Secure/SameSite cookie settings.

Session initialization restores through refresh. In-tab requests share one promise;
Web Locks serialize cookie mutations across tabs. Inside the lock, recheck safety
metadata and request a fresh in-memory session from BroadcastChannel peers before
rotating. Access credentials may be shared through the same-origin channel only in
memory. Persistent safety metadata contains only an independent nonce and operation
state; it is not proof of authentication and contains no credentials or personal
data. SessionStorage holds only an allowlisted OAuth return destination, never
codes or credentials. Do not add Zustand persistence or IndexedDB token storage.

Write a refresh-in-progress marker before the request. A crash, timeout or uncertain
rotation result blocks further automatic rotations across tabs/reloads until fresh
sign-in. Never retry a possibly consumed refresh cookie. A definitive refresh 401
clears user/session memory; a temporary failure produces an unavailable state
without falsely asserting server-side invalidation. Logout invalidates memory and
caches immediately, fences pending refresh responses, serializes backend logout and
synchronizes peers. Even an unconfirmed logout stays locally signed out.

Without Web Locks or BroadcastChannel, reuse a fresh peer session where possible
but do not issue automatic cookie rotations. Fresh explicit sign-in is the safe
fallback. If safety storage is blocked, fail closed and explain browser settings.
This deliberately favors strict backend reuse detection over seamless operation in
unsupported/restricted browsers. Do not weaken backend security or add a race-prone
storage lock/timeout takeover. Authentication never depends on an unsigned tenant
or role value from the client.

Successful sign-in and restoration check the member's workspace list. Route to
creation, selection or the active workspace overview. Resume a pending
invitation when returning from sign-in or verification. Keep return destinations
on an explicit allowlist and discard their queries and fragments. Registration
continues to verification without signing in. Password reset clears local auth.

Workspace activation uses the shared session lock and replaces the in-memory
access token only after validating the response for the same user, session family
and requested workspace. Broadcast the new session to peers. Abort previous
queries and discard responses from an older account or workspace context. If
creation succeeds and activation fails, the form retries only activation.

Capture invitation tokens from the email fragment and remove the fragment using
the existing link handler. The single-use invitation token may stay in this tab's
session storage for up to 30 minutes so it survives an OAuth redirect. Other link
codes and all authentication tokens retain their existing storage rules. Clear
the pending invitation on completion, terminal failure or logout. If tab storage
is blocked, keep it in memory during client navigation and reopen the email link
after a full reload.

## Workspace shell

`/workspace/[organizationSlug]` uses a nested layout. Validate the slug against
the authenticated member's workspace list. Render the shell only when its ID and
role match the active session. Opening an accessible but inactive workspace
requires explicit activation. The URL and client gate never grant access to
backend resources. Keep private feature data behind Gateway authorization.

Use the shared shadcn sidebar and header, with a 240px expanded rail, 56px
collapsed rail and 56px header. Persist the sidebar preference in the presentation
cookie. Keep sidebar and content scrolling independent. Use the mobile sheet and
retain keyboard navigation, focus and a skip link. Define destinations centrally
in `components/layouts/workspace/navigation.ts`. Keep unavailable destinations
disabled until their feature exists.

Place the workspace switcher beneath the wordmark and the account menu in the
sidebar footer. The workspace header contains breadcrumbs and a keyboard-accessible
search for implemented workspace pages. Keep theme selection in the Account tab.
Use the available width beside the
sidebar with responsive content gutters. Settings use horizontal navigation and
aligned form rows. Settings dialogs share consistent insets and a separate
action footer, with scrolling for short viewports.

Settings groups workspace and personal pages into separate icon tab strips inside
the confirmed workspace shell. Personal has Account, Security and Session. Account
contains profile, verification, password recovery and theme controls. Security
contains connected accounts. When a workspace is active, existing account links resolve to
the equivalent settings tab. Account settings remain accessible without a workspace.
Use 40px action buttons and section rows that stack on small screens. The Appearance picker shows Light, Dark and System previews and marks the saved choice.
Match workspace control visibility to Identity permissions. Keep queries scoped
to the account and active workspace. Revalidate organization membership after
changes and replace the route after a confirmed slug update.

Connections use fresh password or provider confirmation. Only non-credential
flow metadata survives the OAuth redirect in tab storage. Keep reauthentication
proofs and callback codes in memory, consume proofs once and complete management
callbacks without replacing the signed-in session. Unlink and logout-all clear
the local session and private data after success.

## Permanent authentication copy rules

- Write concise, natural, professional user-facing text.
- Never expose internal implementation details unnecessarily. No JWT, BCrypt,
  Redis, UTF-8, HTTP status codes or technical jargon in normal authentication UI.
- No filler subtitles, decorative labels, unnecessary descriptions or repetitive
  helper text. No generic AI copy, marketing slogans, excessive em dashes or emoji.
- Do not add text simply to fill empty space. Show helper text only when useful.
- Show validation errors when relevant instead of listing technical constraints.
- Preserve approved headings and visual hierarchy; no unrequested sections, cards,
  badges or notifications.
- Password helper: “Use at least 15 characters.” Enforce Unicode validity, character
  count and the existing 72-byte limit internally. Exceeding it produces a clear
  message asking for a shorter password or fewer special characters.
