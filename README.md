# Canvas

An infinite canvas of connected text cards. Drop a thought, draw an arrow to the next one, and grow
a map of how ideas relate. Cards can also contain their own sub-canvas, so the same structure works
at more than one level.

> [!IMPORTANT]
> **This is a self-hosted template, not a hosted service.**
>
> I built Canvas for my own use and publish the source so you can run your own copy.
>
> - There is **no public instance**, no sign-up, and no account you can use.
> - I **do not provide** Firebase credentials, API keys, or access to my project.
> - I **do not publish an APK** for general use. You build the app yourself.
> - It is provided **as-is**: no uptime, support, or update guarantee.
>
> To use sync you need a **Firebase project you own**. The steps below walk you through it.

**Status:** personal project. Android app plus an optional MCP server. Firebase Auth + Firestore.

> The repo is named `graqanvas` for historical reasons; the app is **Canvas**, the package is
> `com.muthukumar.graqanvas`, and the backup format id is `graqanvas`.

## What's inside

- **Infinite canvas** — pinch zoom 10–400%, drag to pan, topographic contour background, smooth
  with hundreds of cards
- **Cards** — double-tap empty space to add one with the keyboard open; cards grow to fit their
  text; double-tap to edit, drag to move, six colours
- **Connections** — select a card, drag its handle to another card for A → B; curved Bézier arrows;
  tap to select, reverse or delete; arrows follow cards while they move
- **Multi-select** — long-press and drag a selection box, move cards together, toggle cards in and
  out of the selection
- **Undo/redo** — two-finger tap to undo, three-finger tap to redo, plus a menu
- **Tidy** — an animated layered left-to-right layout, with unconnected cards in a grid
- **Export/import** — PNG, JSON backup and Mermaid through the share sheet; import a JSON backup
- **Search and fit** — the camera flies to a matching card; fit the whole map to screen
- **Depth (v2)** — cards can hold their own sub-canvas, with connection semantics and graph
  synthesis
- **Read mode and page cards** — longer reference material as a single card body
- **Sync** — email/password sign-in once, then Firestore with an offline cache and live updates

**Non-goals:** collaboration, real-time multi-user editing, Markdown or images inside cards (v1),
edge labels, a web client.

## Architecture

```
Android app ──► your Firebase project
     │            ├─ Authentication (email + password)
     │            └─ Cloud Firestore (offline cache + live sync)
     │
     └── optional: MCP server (`mcp/`) for agent access to the same data
```

## Requirements

| | Required | Notes |
|---|---|---|
| JDK | 17 | Bundled with Android Studio |
| Android Studio | Latest stable | Or the command-line SDK |
| Android device | 8.0+ (`minSdk` 26) | `targetSdk` 36 |
| Firebase project | Yes | Auth + Firestore |
| Node.js | 20+ | Only for the optional MCP server |

Firebase's free Spark plan is enough for personal use. See
[Firebase pricing](https://firebase.google.com/pricing) for current quotas.

## Build and install

```bash
git clone https://github.com/muthhukumar/graqanvas-oss.git
cd graqanvas-oss

# Recommended: change android/app/build.gradle.kts
#   applicationId = "com.muthukumar.graqanvas"
# to something you own, and register that ID in Firebase.

cd android
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Release build, signed with **your** key — create a git-ignored `keystore.properties` in `android/`:

```properties
storeFile=your-release.keystore
storePassword=…
keyAlias=…
keyPassword=…
```

then `cd android && ./gradlew assembleRelease`.

## Connect your own Firebase project

1. Create a project at <https://console.firebase.google.com>.
2. **Add an Android app** using your `applicationId`.
3. Add your debug and release SHA-1/SHA-256 (`cd android && ./gradlew signingReport`).
4. Download `google-services.json` to `android/app/google-services.json`. It is git-ignored.
5. Enable **Authentication → Email/Password**.
6. Create **Firestore** in production mode. Pick the region carefully; it cannot be changed later.
7. Deploy `firestore.rules`:

   ```bash
   firebase login
   firebase use --add
   firebase deploy --only firestore:rules
   ```

   The checked-in `.firebaserc` points at my project — replace it or delete it before deploying.

8. Build again.

**Do not** reuse my project. Its rules only allow my account.

## Optional: MCP server

`mcp/` exposes the same canvas to an MCP client (Claude Desktop, for example) so an agent can read
and edit cards. See `mcp/README.md`. It signs in with your Firebase user, so the same rules apply.

## Configuration

| Setting | Where | Default | Notes |
|---|---|---|---|
| `applicationId` | `android/app/build.gradle.kts` | `com.muthukumar.graqanvas` | Change it; must match your Firebase Android app |
| Firebase config | `android/app/google-services.json` | none | Yours, git-ignored |
| Firestore rules | `firestore.rules` | single-user | Review before sharing |
| Firebase project | `.firebaserc` | mine | **Replace it** |
| MCP server | `mcp/` | off | Optional, Node 20+ |

## Data ownership

- **You own your data.** Cards and edges live in your Firestore project, with an offline cache on
  the phone.
- Export a JSON backup from the share sheet before uninstalling or switching projects.
- I cannot see or recover anything. There is no server of mine in the path.
- If you let other people use your Firebase project, their data is your responsibility.

## Troubleshooting

| Symptom | Cause | Fix |
|---|---|---|
| `File google-services.json is missing` | Firebase not configured | Add `android/app/google-services.json` |
| `No matching client found for package name` | `applicationId` ≠ Firebase app | Re-register or fix the ID |
| `PERMISSION_DENIED` | Rules not deployed / wrong user | Deploy `firestore.rules` |
| Sign-in works in debug, not release | Release SHA missing | Add release SHA-1/SHA-256 |
| Cards vanish after reinstall | Local cache cleared before sync | Sign in and wait for Firestore to restore; restore a JSON backup |
| `INSTALL_FAILED_UPDATE_INCOMPATIBLE` | Same app ID, different key | Uninstall or change `applicationId` |

## License

MIT. See [LICENSE](LICENSE).

The license covers the code. If you publish your own build, please use a different app name and
icon so users do not confuse it with mine.

## Security

Please **do not open public issues for vulnerabilities**. Report them privately with GitHub's
[private vulnerability reporting](../../security/advisories/new). I do not run a public instance,
so reports should be about the code itself.

Your real security boundary is your Firestore rules, not the Firebase config. The config is
embedded in every APK and is not a secret; lock the rules to your UID.

## Contributing

This is a personal project published as a template. **I am not accepting pull requests or feature
requests**, and issues are not monitored. Fork it and make it your own. That is what it is for.
