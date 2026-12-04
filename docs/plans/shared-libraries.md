# 0.17 plan: shared libraries

Status: **decided, not started.** Written 2026-11-29; the owner chose the recommended option for
all four decisions the same day. No code changes yet.

## Why

Nagisumi (the launcher) and later standalone apps (file manager, video player, music) should reuse
Scrollback's code instead of copying it. Nagisumi's roadmap keeps its Phase 1 ("Shared libraries
from Scrollback") on hold until Scrollback does this split. Nagisumi's rule is: shared code comes
from libraries published by Scrollback, and Nagisumi never pastes Scrollback code.

Nagisumi's Phase 1 is done when it builds against at least a **design** library and a **servers**
library from Scrollback. This plan gets Scrollback to that point without changing what Scrollback
users see.

## What Scrollback looks like today

Everything is one Gradle module, `:app`. The parts Nagisumi wants, and what holds them to the app:

| Part | Files today | Tied to the app by |
|---|---|---|
| Design tokens | `ui/theme/Tokens.kt`, `Theme.kt` | nothing |
| Design components | `Glass.kt`, `Chrome.kt`, `GlassScreen.kt`, `SwipeTabs.kt`, `PlaybackUi.kt` | the tokens |
| | `ui/components/Common.kt` | the media database (`MediaEntity`), `LocalContainer` |
| | `ui/components/LocalNetworkPrompt.kt` | `remote/LocalNetwork.kt` |
| Redirect-safe HTTP | `remote/Http.kt`, `Redirects.kt` | nothing |
| Test connection, alternate address | `remote/ServerProbe.kt`, `DirectAddress` in `Http.kt` | nothing |
| Local network permission | `remote/LocalNetwork.kt` | nothing |
| Server accounts and sign-in | `accounts/ServerManager.kt`, `Accounts.kt`, `remote/nextcloud` | database, media sources |

So the design tokens, most components and the whole network core can move almost as they are. The
servers screen and the account manager are tangled with Scrollback's own database and need more
work first.

## Proposed modules (0.17)

Two library modules inside this repo. `:app` depends on them, so Scrollback keeps working exactly
as before.

1. **`:core:net`**: `Http`, `RemoteAuth`, `Redirects` and `RedirectInterceptor`, `ServerProbe` and
   `Explain` (Test connection and its plain-language errors), `DirectAddress` (alternate address and
   fallback), `LocalNetwork`. `Downloader` stays in `:app` because it uses `MediaEntity`.
2. **`:core:design`**: the `Sb*` tokens, the theme, haptics, `Glass`, `Chrome`, `GlassScreen`,
   `SwipeTabs`, `PlaybackUi`, and `LocalNetworkPrompt` (which then depends on `:core:net`). The parts
   of `Common.kt` that use the media database stay in `:app`.

Later, not in 0.17: a **servers** library (account model, sign-in with Login Flow v2, alternate
address per server, the Servers screen), once the account manager no longer reaches into the media
database. After that: the WebDAV/SFTP/SMB file layer, the Subsonic and Jellyfin clients, the player,
Nearby share and the update checker, in the order a consumer needs them.

Package names stay as they are (`app.scrollback.remote`, `app.scrollback.ui.theme` and so on), so
the move is files plus Gradle wiring, with no rename. Each module gets an Android namespace such as
`app.scrollback.core.net`.

## How Nagisumi gets them

1. **While working on one machine:** Nagisumi adds Scrollback as a Gradle composite build
   (`includeBuild("../Scrollback")`) and depends on `app.scrollback:core-net`. No publishing needed.
2. **For Nagisumi's CI and for other people:** publish versioned artifacts. Scrollback's repo is
   public, so **JitPack** can build a git tag with no account or token. GitHub Packages also works,
   but it needs a token to download even public packages, which makes Nagisumi's CI harder.
3. Library versions follow Scrollback's tags: tagging `v0.17.0` publishes `core-net` and
   `core-design` at `0.17.0`.

## Design: what is really shared

Nagisumi has moved to its own **Ink & Paper** look: e-reader calm, thin rules, no springs. Its
design notes say its motion deliberately differs from Scrollback's springs. Scrollback's design is
One UI glass with spring motion. Giving Nagisumi Scrollback's glass components would fight
Nagisumi's own rules.

So the honest split is:

- **Shared:** neutral building blocks that don't decide how an app looks: haptics, `swipeTabs`, the
  local-network prompt logic, maybe base spacing.
- **Each app's own:** colours, glass, springs and type. Scrollback keeps its glass look in
  `:core:design` for its own standalone apps, and Nagisumi keeps its Ink & Paper tokens.

Decided: neutral pieces only (see Decisions). Nagisumi's roadmap still says "design library",
so its Phase 1 wording should change to match when Nagisumi starts using these libraries.

## Steps

| # | Step | Size | How it's checked |
|---|---|---|---|
| 0 | Add a GitHub Actions workflow: build plus unit tests | Small | CI on the PR |
| 1 | Create `:core:net`, move the network core | Small | CI; owner runs the app |
| 2 | Create `:core:design`, move tokens and components | Small | CI; screens look the same |
| 3 | Add `maven-publish` and `jitpack.yml`, tag a test version | Small | JitPack build log |
| 4 | Nagisumi: composite build, then its sign-in HTTP moves to `:core:net` | Medium | Nagisumi PR |
| 5 | Later: servers library | Medium | separate plan |

Each step is its own PR. Steps 1 and 2 change no behaviour: same screens, and the release APK size
before and after goes in the PR.

## Risks

- **No CI in Scrollback today.** Without step 0, every move is checked only when the owner builds
  it, and a broken import shows up late.
- **R8 and resources.** Library modules need their own consumer ProGuard rules (for example for
  OkHttp) so the release build keeps shrinking correctly.
- **Two HTTP stacks for a while.** Nagisumi already has its own small OkHttp client for Nextcloud
  sign-in. It keeps working until step 4 replaces it, so nothing breaks in between.

## Decisions (2026-11-29, the owner picked the recommended option for each)

1. **Design library scope:** share only neutral pieces (haptics, `swipeTabs`, the local-network
   prompt logic). Colours, glass, springs and type stay each app's own.
2. **Publishing:** a Gradle composite build while working on one machine, plus JitPack tags for
   Nagisumi's CI. Not GitHub Packages.
3. **First libraries:** `:core:net` and `:core:design` in 0.17. The servers library comes later.
4. **CI first:** add a build-and-test workflow to Scrollback (step 0) before any code moves.
