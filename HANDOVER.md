# Session handover — read before resuming

## 1. Current state and owner decisions (30 December 2026)

This section is current. Everything after it is the November record, kept for reference; where they differ, this wins.

**Owner decisions**

- v1 is **quick manual entry**, opened by a shortcut or gesture right after paying. SMS and notification reading are out of v1 and may return later only as a “tap to add” helper. The reasons are at the top of [prd.md](prd.md).
- Gestures in general, not back tap alone: use whichever each phone maker offers, with the Quick Settings tile and widget as the dependable options.
- 26 December: the owner asked to start family sharing now instead of waiting for the two-week trial. Billing still waits.
- Before the UI step, build what a Play launch needs from the personal app, one at a time: backup and restore (done), spreadsheet export (done), app lock (done), and the user's own categories (done). The UI step is next.
- Development moved from Arch to Windows, with dual boot. Either can continue from this file. Push before switching.
- Test phone is now a OnePlus 7 (GM1901, Android 12), since 29 December. Before that it was a vivo T3 Pro 5G (V2404). The second phone for family tests is the Redmi Note 11T 5G (21091116AI, Android 13); its November test apps were removed on 30 December.

**In `main`** since 30 December through pull request 2 (app 0.11.1, version code 16). `feat/family` is finished. The next step is the UI, on branch `feat/ui-design`, which starts from that `main`: the owner chose **Auto meter** on 30 December. The owner approved it with its family pages (`design/mockups/meter-family.png`) the same day. All pages and pop-up windows are built; the first-run setup, the app icon and the name follow. Built so far, oldest first:

- **App 0.9.0 (version code 12):** refunds, who an expense was for, find expenses and weekly review. 112 JVM tests, lint and debug and release builds pass. On the vivo, 26 December: all 56 Android storage tests passed, and 0.9.0 was installed over 0.8.0. Seen working there with made-up entries, since removed: saving who an expense was for and the name suggestions; a partial refund, one that was too large, and lowering an expense below its refund; the month total after a refund; the weekly review and the week before; finding by word, person and amount; opening a refund's expense; deleting an expense with its refund. Not tried on screen: a refund in a later month than its expense, more than one refund on an expense, removing a refund on its own, and the export with refunds (all covered by the storage tests). The screens stay plain until the owner starts the UI step.
- **Family server (27 December):** the database, and now the API with sign-in checks, invite codes and syncing. Nothing is hosted. A story of three made-up people runs through the API against a real local Supabase in the backend workflow (`gh workflow run backend.yml --ref feat/family`). Deliberately breaking 11 checks made the tests fail each time.
- **Family sync on the phone (27 December):** Room schema 5, a queue of changes and the sync itself, without screens and without internet permission, in app 0.9.1 (version code 13). 117 JVM tests, lint and debug and release builds pass. All 66 Android storage tests passed on the vivo, ten of them new: syncing two made-up phones with a made-up server, and upgrading a version 4 database. The first run failed in five tests, all because of the tests themselves: old version numbers, an old trigger name, and a made-up server that checked things in another order than the real one. The phone has not yet exchanged anything with a real server. 0.9.1 was then installed over 0.9.0 on the vivo with a made-up expense in it. The expense was still there and could be corrected and deleted. It has been removed, and the test app too.
- **Sign-in (28 December), app 0.10.0 (version code 14):** Google sign-in, its encrypted storage and the connection to the family server, in a plain section on the home screen. The app now has the internet permission; only `Https.kt` may use it. 127 JVM tests, lint and debug and release builds pass, with and without `android/family.properties`. The owner's Supabase project (Free, ES256 key) and Google clients exist and answered correctly.
- **Server online (29 December), for tests only:** `ops/tooling/deploy-family.sh` put both migrations, `INVITE_CODE_KEY` and the `api` function on the owner's project. It turned out to be in **Tokyo, not Mumbai**. That is fine for testing; the launch project must be a new one in Mumbai. From outside, requests without a sign-in, with the public key, with a forged sign-in and straight to the `family_*` functions or private tables were all refused. The first run stopped at the invite key because the CLI wants `--yes`; the script now passes it.
- **Test phone since 29 December:** a OnePlus 7 (GM1901, Android 12). The vivo is no longer available, so its results below do not carry over. All 69 Android storage tests passed on it, three of them new. App 0.10.0 was installed. **The owner signed in with Google and the hosted server recognised them.** The sign-in is stored encrypted and there were no crashes. Not tried: signing out, renewing after an hour, and a second account.
- **Syncing and plain family screens (29 December), app 0.11.0 (version code 15):** start a family, invite, join, members, remove, leave, the family's expenses and month total, a “Share with family” switch in quick entry and sharing or taking back from an expense's own window. It syncs by itself; see “Syncing and plain screens” in [buildplan.md](buildplan.md). Adds the silent `ACCESS_NETWORK_STATE` permission. No schema change. 133 JVM tests, lint and debug and release builds pass, with and without `android/family.properties`. All 75 Android storage tests passed on the OnePlus 7, six of them new; one first failed because the test compared two kinds of number. 0.11.0 is installed over 0.10.0. Seen working on the phone with the real test server, one person and made-up entries: no switch in quick entry before being in a family; a wrong code explained; starting a family; a private and an undone expense staying out of it; a shared one arriving; one shared just before the app was closed being sent by the background job about 30 seconds later; correcting the amount and category; a refund lowering the family total; taking back; sharing an existing expense; making an invite code; leaving as the last member, which deleted the family, kept the own list and stopped the background job. No crashes. Everything made up was removed. The server still has the name “Tester” for the owner, offered and changeable when they start or join a family. **Not tried:** joining with a real code, a second person's expenses, removing someone, no internet, the half-hourly sync, signing out, and a refused expense on the screen.
- **Two-person test (30 December), app 0.11.1 (version code 16) on both phones:** passed with the real test server, two Google accounts and made-up entries, since removed. Both phones showed the same total after sharing, correcting amount and category, a refund, taking back, deleting an expense with its refund, removing a member and leaving. Private expenses never arrived. Also seen: a wrong and a used code refused; five tries an hour per person, correct ones included; someone else's expense can be read but not changed; in airplane mode changes wait, marked “not sent yet”, and went out 60 to 80 seconds after the internet returned with the app closed; the half-hourly sync ran by itself with the app closed, proved by opening the app in airplane mode afterwards; signing out stops the background jobs, and a correction made while signed out was sent after signing in again; the OnePlus was still signed in hours after its sign-in. 133 JVM tests, lint and debug and release builds pass; the phone storage tests were not rerun, because only the `app` module changed.
- **Fixed in 0.11.1, both seen working:** the “no longer in the family” message was kept in memory only and was lost if the background sync found out first; an invite code stayed on the screen after it was used, and even in a new family.
- **Quick entry in the Auto meter look (30 December), app 0.12.0 (version code 17):** the meter, its own number pad, category buttons that save, date, note and who for, the Share switch, and a saved message with the auto. Colours, fonts and shared parts are in `MeterLook.kt`, the entry itself in `QuickEntry.kt`; other pages still use the plain look and `ExpenseForm.kt`. The font is Anek Latin (OFL 1.1), its licence in `assets/licences`. No new permission and no schema change. 135 JVM tests, lint and debug and release builds pass. Installed over 0.11.1 on the OnePlus 7 and the Redmi. Seen working on the OnePlus with made-up entries: typing on the pad, a missing amount explained, note and who for, yesterday, the calendar, saving and Undo, and a half-typed amount kept after switching apps, in light and dark. Tried there in a temporary build that imitates other sizes: 360 × 640 dp, text at 200%, eighteen categories with long names, a sideways and a shared screen, and the Share switch. Not tried: saving a shared expense through the new switch, a screen reader, real rotation, the new box on the Redmi, and the longer Undo time for people who set one in Android.
- **Home screen in the Auto meter look (2 January), app 0.13.0 (version code 18):** The month total on the meter, the month as a city (`City.kt`, its rules in `MonthCity.kt`), then what is due, categories with a limit, the other categories behind one tap, and expenses by day. Tapping a building goes to that day. Find expenses, weekly review, family and a new Settings page are behind the three dots; everything that is set up once moved to Settings. 143 JVM tests, lint and debug and release builds pass. No new permission and no schema change. Installed over 0.12.0 on the OnePlus 7; the Redmi still runs 0.12.0. Seen working on the OnePlus in a separate test app with made-up entries, since removed: both months, light and dark, a 360 dp wide screen, 200% text, sideways, going to a day from its building, adding an expense, adding a due one, a full refund, limits, weekly review, finding, every part of Settings except export, and a new user. In the real app: opening, Settings and the lock. Fixed there: black text in dark mode, and the city out of sight sideways. Not tried: a screen reader, a total below zero, the look of the lock page, the new look on the Redmi, and family sharing from the new pages.
- **Family pages in the Auto meter look (2 January), app 0.14.0 (version code 19):** in a family, the home screen has the tabs Mine and Family next to the month (`FamilyMonth.kt`). The Family side shows the shared total, a city whose windows have the colour of who paid, each person's total, and shared expenses by day; an expense opens in a sheet with Stop sharing. `FamilyPage.kt` now holds only the members, the invite code, and starting, joining and leaving. Yellow is always you; the others get a colour by member ID, so it stays the same on one phone but differs between phones. The colours of a fourth and fifth person, lilac and white, were chosen now and are not in the approved picture. List pages have a back arrow instead of Done, and get shorter when the keyboard opens. 146 JVM tests, lint and debug and release builds pass. No new permission and no schema change. Seen working on the OnePlus in a separate test app with a made-up family and server, since removed: both tabs, two months, opening an expense, stopping sharing, an invite code, removing someone, no longer being in the family, a wrong and a right code, starting and leaving, being a member who did not start it, no connection with a change waiting, a refused expense, sharing through the switch in quick entry, five people, a 40-letter name, dark, 360 dp, 200% text and sideways. Fixed there: the keyboard pushed the start page under the clock and covered Join. **Two-person test (2 January):** 0.14.0 is installed on both phones and passed with the real test server, two Google accounts and made-up entries, since removed. Seen: starting, joining with a real code, a shared and a private expense from each phone through the new switch, equal totals on both with the right names, correcting an amount, a refund, opening the other person's expense without being able to change it, stopping sharing, removing a member with the message on their phone, and leaving as the last one. The Redmi lost its connection once by itself: the card said so, and “Try again” caught up. No crashes. **Not tried:** a screen reader, sending the code to another app, changes waiting offline in this version (only with the made-up server), and the Android storage tests, which were compiled but not rerun. **Next:** the full look for the pop-up windows (edit, refund, limits, categories, repeating, backup) and for find and weekly review; then an app icon and name.
- **Pop-up windows, Find expenses and Weekly review in the Auto meter look (2 January), app 0.15.0 (version code 20):** every window is now a sheet from the bottom (`Sheets.kt`) with a title, a close button and its buttons always in sight: edit expense, money back, limits, categories, repeating expenses, backup, restore, export, and the family questions. An amount is changed on the meter with the same number pad as quick entry. Editing now has a **Save** button: a category is chosen first instead of saving by itself, which only quick entry still does. Deleting an expense, a refund or a repeating expense asks once more. Weekly review has the week as a street, where a day with more spending gets more lit floors. 147 JVM tests, lint and debug and release builds pass. No new permission and no schema change. Installed over 0.14.0 on both phones. Seen working on the OnePlus in the separate test app with made-up entries, since removed: each of those windows, wrong amounts and names explained, a partial refund while other changes wait underneath, deleting an expense with its refund, a backup saved, refused with a wrong password and restored, light and dark, 360 dp, 200% text, and the edit window sideways. Not tried in this version: saving an exported file, the Android storage tests (compiled only), and a screen reader.
- **Two gaps closed in 0.15.0:** if a sign-in ends by itself, the home screen says so and offers to sign in, until it is dismissed. An expense the server refused says “not shared”, or “change not shared” if the family still has the version before, and its window gives the reason. Both seen with a made-up server, not with the real one.
- **The app needs a name before launch.** “Family Expense Tracker” is a working title. The name people see can change later. The application ID, still `dev.expensetracker.prototype`, cannot change after the first Play upload, so settle both before that. A new ID also needs new Google sign-in clients.
- **Not tried:** both phones changing things offline at once, a screen reader and real rotation on the family screens.
- **Next for family sharing:** the gates at the end of “Syncing and plain screens” in [buildplan.md](buildplan.md) come before anyone outside the test uses it. See also the [runbook](ops/runbooks/hosted-family.md). On Arch, copy `android/family.properties` over from Windows, and add an Android client in Google for that system's debug key.

- Quick-entry pop-up, “Add expense” launcher icon, Quick Settings tile, widget, and a home screen with month total, categories, list, edit and delete.
- Typed expenses are stored in the existing encrypted database, which the app now opens for the first time. See the scope change in [buildplan.md](buildplan.md) for the design.
- Optional evening reminder, off by default. It needs two of the app's three permissions: notifications, asked for when it is turned on, and running after a restart.
- Repeating expenses: amount, category, note and day of the month. When one is due the home screen offers Add, Change or Skip, and the quick-entry box shows a “1 due” link. Nothing is added without a tap. Room schema 4 adds only the `repeating_entry` table.
- Monthly limits: one per category, in force from the month it is set until it is changed or removed. The home screen shows spent and left, or how far over. One notification at 80% and one at 100% per category and month, naming the category but no amount. Unspent money does not carry over. No schema change: this uses the existing `personal_budget` and `budget_alerts` tables.
- Backup and restore: one file, locked with a password the user chooses, saved wherever Android's file picker can reach. Restoring replaces everything on the phone in one transaction, or changes nothing. Design in [buildplan.md](buildplan.md). No new permission.
- Spreadsheet export: one month or all months as a CSV file with date, amount, category and note. It has no password, and the screen says so before saving.
- App lock: the home screen needs a fingerprint or the phone's PIN, pattern or password, on a fresh start and after a minute away. On by default if the phone has a screen lock. Quick entry stays open. Adds the silent `USE_BIOMETRIC` permission. It guards the screen, not the database key.
- Own categories: add, rename, hide and bring back, never delete. Expenses keep a hidden category. Its limit stops until it is back. One used by a repeating expense cannot be hidden. No schema change. Names are unique including hidden ones.
- SMS permissions, the permission check and the fictional demo were removed.

**Verified on Windows:** 107 JVM tests, lint, debug and unsigned release APK/AAB builds, compilation of the Android tests, and both static checks pass on the 0.8.0 code. Room schemas 1 to 3 and dependency locks are unchanged; 4 is new. The amount/date edit rule was also checked against plain SQLite.

**Verified on the vivo (Android 16), 25 December:** app 0.1.0 installs and starts. All 38 Android storage tests passed at source `2e692a9`, including the two new ones and the changed migration test. See [the device record](ops/release/device-storage-verification.md) for the method; this phone freezes background test processes after about 10 seconds, so tests run one at a time.

**Raw database key:** the random key now goes to SQLCipher in raw form, skipping a slow password-stretching step on every connection. All 38 Android tests passed again with it, in 55 seconds instead of 126. Databases made by earlier 0.1.0 builds cannot be opened by it. With the owner's agreement the vivo's data was cleared and it now runs this build.

**Seen working on the vivo:** quick add opens in about 0.8 seconds from a cold start with the keyboard and all ten categories; empty amount refused; save, automatic close and undo; edit of amount, category and date; delete; entries kept through an app update; the Quick Settings button, added from the app's own set-up section and opened through the system's tile command. Two problems found there were fixed: the category buttons moved when a message appeared, and the keyboard covered the date and Delete buttons while editing.

**Confirmed by the owner on the vivo:** the widget, the Quick action gesture and opening the tile from the lock screen.

**Evening reminder on the vivo:** turning it on asked for permission, the notification appeared when its job was run early by command, and tapping it opened quick entry and cleared it. The first version used an alarm. The phone froze the closed app after about 12 seconds and deleted the alarm, so nothing arrived. The system job that replaced it was still there after the freeze. **Repeating expenses on the vivo:** all 40 Android storage tests passed with schema 4, including upgrading a version 3 database holding typed expenses, and confirming or skipping each month only once. The app was then updated from 0.2.0 to 0.3.0 with an expense in it, which came through unchanged. Seen working there: an invalid day refused; the due card with Add, Change and Skip; a double tap on Add saving once; the “1 due” link; editing the day; deleting a repeating expense without losing its past expenses. All test entries were removed.

**Monthly limits on the vivo:** all 43 Android storage tests passed, three of them new: carrying a limit forward, giving each alert once a month, and staying quiet about a limit already passed when it is set. Seen working in the app: setting, raising and removing a limit; no alert below 80% or for an undone expense; one alert at 80%, replaced by one at 100%, and no repeat; tapping an alert opens the app; the month before is unaffected. Alerts wait five seconds after saving, so Undo comes first. One problem was fixed: reopening a limit put the cursor before the old number, so new digits were added to it. The test entries were removed by putting back a copy of the data taken beforehand, because alert records outlast deleted expenses. Not tried: the permission prompt when a limit is set with notifications off.

**Backup on the vivo:** all 50 Android storage tests passed, seven of them new: moving a ledger to a store with a different key, updating an open screen, short and wrong passwords, a version 3 backup, and refusing an impossible amount or a broken link without changing anything. That last one found a real fault: a commit refused for a broken link left the database stuck in a transaction, so links are now checked before the commit. Seen working in the app: mismatched passwords refused; saving to Downloads, also after Android closed the app behind the file picker; a wrong file, a cut-short copy and a wrong password each explained; restoring onto an empty app with a new key; the warning and replacement when the phone already has expenses. Opening a backup takes about two seconds because the password is stretched on purpose. All test data and files were removed. Not tried: Google Drive or another cloud provider, a second physical phone, and thousands of expenses.

**Export on the vivo:** all 51 Android storage tests passed. In an earlier run one backup test did not finish. Android's event log shows `am_app_frozen` from vivo's `fast_freezer` two seconds after that test started, just after the screen went off; the same test then passed 26 times in a row. **Run the phone tests with the screen on.** Seen working in the app on 26 December: nothing to export; the warning and the month list; one month and all months saved to Downloads, also after Android closed the app behind the file picker; amounts adding up to the total on the screen. Excel read the dates and amounts as real values, showed a Hindi note, ₹ and an emoji correctly, and did not run a note starting with `=`. Its date column shows `####` until widened. Test entries and files were removed. Not tried: Google Sheets.

**App lock on the vivo, 26 December:** all 51 Android storage tests passed again. Seen working in the app, with the owner unlocking: the prompt on a fresh start; no amount, note or category readable while locked; no repeated prompt after Cancel; adding an expense from the locked screen; no prompt after 15 seconds away; locking during more than a minute in the file picker, with the file still saved and its message shown after unlocking; turning the lock off asks again, and Cancel leaves it on. Test entries and files were removed and the lock left on. Phone tests of the home screen now need the owner to unlock it. Not tried: a phone without a screen lock, Android 10, and rotation while the prompt is open.

**Own categories on the vivo, 26 December:** all 54 Android storage tests passed, three of them new: hiding with a limit and a past expense, own and renamed categories after a restart, and refusing to hide one that repeats or is the last. The backup test now also carries an added, a renamed and a hidden category to another store. Seen working in the app: an empty and a taken name refused; using a new category in quick entry; renaming it, with its past expense following; hiding it, so quick entry no longer offers it while its past expense could still be corrected in it; bringing it back. One problem was fixed: an open section closed by itself when a new category total appeared above it. The owner's data was put back afterwards. Only covered by the storage tests, not tried on the screen: hiding a category that has a limit or a repeating expense.

**Reminder confirmed on the vivo:** on 25 December it arrived by itself at 21:00:52, with the screen off since 20:57 and the app closed since 16:51, and scheduled the next one. **Still to confirm:** the next day, and after a restart.

**Not verified on a phone:** large text, a screen reader and rotation.

**Gesture on the vivo:** Settings has a **Quick action** screen: hold Volume down with the screen off, then **Open app**. Its list offers “Add expense” separately from the main app. It does not work during music playback. The “Gestures” list with one-finger swipes is TalkBack's, not this.

**This batch was written and checked by one session**, not the three separate agents described in the workflow document.

**Next**

1. Confirm the evening reminder comes again the next day and after a restart (above).
2. The UI design step, started 26 December. The owner chose Auto meter, see [design/README.md](design/README.md). Quick entry, the home screen and the family pages are built. Details and done conditions are in the order of work at the top of [buildplan.md](buildplan.md). **Tell the owner when UI work starts** and show mock-ups before coding.
3. Start two weeks of real use by two people.

The vivo may now hold the owner's real expenses. Install updates over the top and never clear its data.

**Standing requirements**

- Follow `prd.md` and `buildplan.md`; ask before changing approach. Make small scoped commits.
- Arrange phone installs and prompts with the owner first. Avoid `connectedDebugAndroidTest`: its default runner collects broad logcat.
- No real expenses, SMS, statements, credentials, signing keys or phone identifiers in Git, logs or reports. Permission to code is not permission to spend or provision cloud services.

**Windows setup:** Java 17 and the Android SDK are in `~/.expense-tracker-toolchain`. In Git Bash, `source ops/release/android-env.sh`, then use `./gradlew` from `android/`. Backend tooling has not been set up on Windows.

## 1a. November instructions and resumed work (historical)

**The owner authorized continuing work on the missing package-1 prerequisites and explicitly connected the phone for debugging.** The earlier handover pause and phone-test deferral are lifted for this agreed work. The owner has since disconnected the phone; arrange any future phone tests first. This is not blanket authorization for unattended installs, spending, cloud provisioning or advancing new package-2 features.

Packages **0 and 1 remain incomplete**; preserve the existing partial package-2 foundations. Current-session changes:
- Added local Supabase/security/seed scaffolding, pinned Deno/Supabase tooling, a Play-adjusted public release-metadata handler, partial OpenAPI/fixtures, independent tests and backend CI. No commerce, auth/household business features, website or staging deployment. See `ops/runbooks/local-backend.md` and `ops/release/backend-foundation-verification.md`. After a reviewed validator typing fix, independent local verification at `ef02547` established typecheck/contracts, 180 handler/contract tests, reset/migration/seed, all 58 pgTAP assertions, actual loopback-only bindings, nine live HTTP/error/immutability probes and a rollback audit. Three separately authored keyless anonymous Data API probes then passed at that same source (public OpenAPI excludes private schema; private profiles rejected 406/PGRST106). Prior probe failures are preserved: the first CORS assertion was overstrict, and CLI 3 intentionally omits public keys when auth is disabled; no source/auth/permission change was needed for the separately reviewed anonymous checks. No authenticated/tenant isolation is claimed. Local stacks were stopped. The CI download blocker was subsequently repaired at **`77247e8`** using the official GitHub asset API for the same versions/hashes, bounded retries and a checksum-reverified archive cache. **Backend cold and warm-cache CI and Android CI are all green on that source.** See `ops/release/ci-download-verification.md` for exact run links, 24 bootstrap tests and limits; earlier 504/partial-transfer failures remain preserved. No new phone run was needed. Integrated backend verification is separate from Android.
- Actual phone execution at `0947c36` exposed **24 failures out of 31 tests** in the Room opener. Separate agents repaired SQLCipher's row-returning logging PRAGMA (`query`, destination `off`, checked status) and added five independent regressions.
- At **`0e31039`**, independent verification passed **78 JVM tests and all 36 actual Android tests** (original 31 + new five), lint/builds and unchanged schemas/locks. See `ops/release/device-storage-verification.md`. Only the separate synthetic library-test APK was installed; the prototype app and SMS were untouched. Test APK remains installed. No logcat or phone identifiers were persisted.

Sections 3–10 below retain the **previous handover snapshot**, not current verification status. In particular, their claims of zero executed Android tests, no backend scaffold, all changes pushed and paused coding are historical. Use this section and linked current verification documents before relying on those statements.

Standing requirements:
- Follow `prd.md` and `buildplan.md`; ask before changing approaches or sequence. Do not change unrelated files.
- Walk the owner through meaningful steps, make small scoped commits, and push reviewed work.
- Use **three separate agents**: implementation, independent test writing, independent execution/verification. The coordinator reviews/integrates; a verifier does not fix code/tests to make them pass.
- The owner authorized the recorded connected-phone tests. Arrange future installs/prompts first. Avoid Gradle connected tests: its default runner collects broad logcat; use reviewed, identifier-redacted direct instrumentation instead.
- No raw production SMS/statements, credentials, signing private keys or phone identifiers in Git/logs/support reports. No spending or cloud provisioning is implied by permission to code.

## 2. Read order

1. This document, then [PRD](prd.md) and [build plan](buildplan.md), especially §§9–10 and the Play migration boundaries.
2. [Development-agent workflow](ops/runbooks/development-agents.md).
3. [Current device storage verification](ops/release/device-storage-verification.md) and [local backend verification](ops/release/backend-foundation-verification.md) and [CI download repair](ops/release/ci-download-verification.md), then historical [settings/budget verification](ops/release/settings-budget-verification.md), [rules verification](ops/release/rules-storage-verification.md), and [prototype evidence](ops/release/prototype-evidence.md).
4. [Android instructions](android/README.md), [core-model](android/core-model/README.md), [core-data](android/core-data/README.md).
5. [Release configuration](ops/release/config.md), [Play readiness](ops/release/play-readiness.md), [distribution checklist](ops/release/distribution-validation.md).

The specifications govern product requirements; progress notes do not override them. Several retained Razorpay/website sections are explicitly **superseded reference**, not active implementation instructions.

## 3. Repository / verified snapshot (historical; see current §1)

- Public source repo (explicit owner override of original private-source plan): https://github.com/dishitaghuge01/expense-tracker
- Branch: `main`; all product changes pushed.
- Last product-code checkpoint: `1ddd18df750055eff6a496462dce224f78ac5e7d`. A later handover-only commit may be HEAD.
- Latest product CI is **green**: [run 42485465210](https://github.com/dishitaghuge01/expense-tracker/actions/runs/42485465210), source `1ddd18d`.
- Independent latest host verification ran source `269027d`; the generated v3 schema and documentation were committed afterward without changing its runtime/test code.
- Before writing this handover the main working tree was clean. Recheck Git/CI rather than assume this snapshot is still current.

### Package status — do not overclaim

| Package | Actual state |
|---|---|
| 0: prototype / distribution validation | Permission-only APK and synthetic demo built; one Redmi USB development check. Play eligibility/track install/update/live-alert gates, identifiers/signing/account setup and volunteer matrix are unfinished. |
| 1: repository / CI | Repo, three Android modules, wrapper/catalog/locks, JVM tests, lint, APK/AAB and schema checks work in CI. **Staging environment/deployment, local Supabase reset/migrate, backend contracts/OpenAPI validation and web typecheck are not implemented.** Production signing and byte-identical clean/cross-directory reproducibility are not established. |
| 2: local engine | **Partial work already done:** money/dates/accounting, consent policy, encrypted-storage opener, partial Room schema/DAOs, rules/undo/coverage/preferences/alert markers. No bank parser/capture/history/dedup pipeline or completed engine. |
| 3–8 | No functional Personal/Household app, auth/leases, sync, billing, pilot or release. Some supporting data structures exist, not those completed features. |

Do not interpret an initial Room schema or a green Android workflow as completion of package 1's entire deliverable.

## 4. Approved decisions (do not re-open without reason)

- **Google Play launch**, not website APK sales. Free installation, **one-time non-consumable Play Billing household unlock**, initially **₹499** for up to five adults, one active capture device per adult.
- Owner may later set supported INR prices such as ₹299/₹399 in Play Console. Existing purchasers retain their licence without paying again, subject to refund/revocation rules. Future purchase UI must use Play-returned pricing, not hardcode ₹499 as a verification rule.
- No Razorpay/website checkout integration. Detailed Play server schema/API/event/restore/refund contract still needs finishing before commerce coding. Billing-model approval is not registration/budget approval.
- Owner intends to publish **as an individual**; no Play Console account yet. Confirm appropriate account classification for this expense-only product before asking them to pay. Relevant public policies are documented, not app approval.
- Owner has **no domain**; purchase can wait during local development. Production domain/application ID/Play signing setup must be settled before public pilot. Do not invent or register a production identity.
- Approved disposable ID: `dev.expensetracker.prototype`. Current local development APK `0.0.3-prototype`, code 3. It must not be promoted to the production Play app. No production key exists.
- Keep all sales closed. No backend/Google OAuth/Supabase/Play configuration has been provisioned.

Policy review found a potential **SMS-based money-management** exception, subject to declaration/review/approval. New personal-account testing currently requires 12 closed-test users opted in continuously for 14 days before applying for production access. Reviewed registration fee: US$25 once, not a confirmed INR charge or authorization to spend. Recheck official requirements at submission; do not claim eligibility from the USB prototype.

## 5. What exists in code

### `android/app`

Single-activity Kotlin/Compose Material 3 prototype: fictional payment demo, explicit-consent READ_SMS/RECEIVE_SMS grant check, refresh on return/relaunch, secure-screen flag and backup exclusions. Probe-started boolean persists in SharedPreferences so revocation/process recreation does not incorrectly reset status to “Not checked.”

**No ledger database is opened by the app. No SMS receiver/inbox query/notification listener, capture, sign-in, billing, sync, real feed or posted reminder exists.** Packaged app has no INTERNET permission. The existing screen remains basic; Home/Personal feed/Review UI is package 3, not completed by data-layer progress.

### `android/core-model`

Pure Kotlin:
- `Inr`: exact integer paise and bounds, normalized statement decimals, known-template amount-digit helper, Indian grouping and checked signed totals. **Not a bank SMS parser.**
- `ReportingDates`: strict ISO/UTC formats, IST reporting, statement date validation, Monday weeks.
- `Accounting`: separately scoped monthly gross/refunds/net/categories/withdrawals, reversals, repeat-record replay and invalid-refund review. **Not cross-source alert deduplication.**
- `CaptureAccess`: independent opt-ins, permissions, pause, registration and lease-state gates. It consumes an **already verified** lease status; it does not verify signed leases or register devices.
- `BudgetThresholds`: integer-ceiling 80%/100% NET-spend thresholds and suppression of prior emissions, including negative/extreme spend. It does not send notifications.

### `android/core-data`

- Per-subject random database secrets wrapped by Android Keystore AES-GCM; subject digests authenticate envelopes and name files. Data lives under `noBackupFilesDir`.
- SQLCipher/Room opener retains the secret until handle close, forces opening/key/schema verification, enables FKs and refuses destructive fallback. Wrapping is available to background work; UI lock is separate.
- `PreservingCipherFactory` supplies a non-deleting corruption handler: upstream default behavior can delete a database. Do not revert this protection or regenerate missing keys over existing DB/journal data.
- JNI/library logging/privacy and actual native opening still require device review; host crypto tests do not prove Android Keystore/SQLCipher behavior.
- Room development schema **v3**, explicit **1→2→3** migrations and frozen exports under `android/core-data/schemas/`.

Eleven tables:

```text
account_alias       personal_category  personal_budget
local_transaction   capture_observation
merchant_rule       sharing_rule       correction_undo
coverage_check      local_settings     budget_alerts
```

DAO behavior includes atomic detected-record/observation insertion, private initial records, replay without overwriting corrections, version-checked category/exclusion changes, monthly budgets, exact merchant scopes, disabled-by-default sharing rules, strict typed undo JSON with insert-only IDs/24-hour expiry, explicit digest-bound coverage confirmation, singleton settings, typed health/checkpoints and identity-scoped once-only alert markers.

Important limits:
- No generic amount/date editing; SQLite triggers also enforce immutability and money bounds.
- Category-name uniqueness uses SQLite `lower(name)` plus typed NFC validation, not full Unicode case-folding parity with PostgreSQL.
- List UPDATEs explicitly encode **one JSON string cell**; don't introduce Room list-placeholder expansion when editing these setters.
- Cached health, stored opt-ins and scan checkpoints **do not authorize capture**. Lock defaults require an explicit current device-lock input; actual biometric/device-credential UI is absent.
- Rule application/preview, bulk correction/undo application, scheduled expiry cleanup, statement CSV workflow, notification posting, cache/outbox/sync tables and full product storage remain unfinished.
- Preserve old schema JSON and add explicit migrations when extending this partial development database. Do not renumber/wipe it to pretend it is a finished “v1 product database.”

## 6. Verification and phone evidence

**Latest actual results:** 78 passing JVM tests (46 model + 32 data), zero failures/errors/skips; lint/build/static checks green locally and in current CI. App unit-test task is NO-SOURCE, not additional passing tests.

**31 Android tests compile; zero executed on Android.** They cover encryption/Keystore/Room/migrations/concurrency but remain deferred. Static host SQLite DDL alignment and schema guards are not device migration/trigger/native proof. Clean byte-identical build reproducibility and production signing are unproven.

Owner's short-term phone: Redmi Note 11T 5G, model 21091116AI, Android 13 (`TP1A.220624.014`). Do not record its unique USB/device ID. Current connection/availability must be checked only when testing is agreed.

- USB installation/launch of v0.0.1 succeeded after Redmi approval.
- First permission-revocation test exposed the in-memory probe-history bug.
- v0.0.2 installed as a same-key update; owner reported both SMS grants and then the expected **Not granted** after denial/reopen. This is owner-reported development evidence only.
- v0.0.3 has **not** been installed; no raw messages read. Further installs/device tests/prompts are deferred by owner request.
- Phone replacement is not full private-history migration: planned shared restore + old-device sync revocation; private categories/rules/history remain on old phone. CSV is portable records, not a full backup. Those replacement features are not implemented yet.

Verifier-built current APK at standard ignored output path:
`android/app/build/outputs/apk/debug/app-debug.apk`

Recorded SHA-256: `99a97e830c58f6c9ab30c500d9f3440b44c3838f827e34bda65e2045fb9a05a7`. Recheck existence/hash before use; build outputs are not Git source and can become stale. CI debug keys/artifact hashes can differ. Never uninstall automatically to resolve a signing mismatch.

## 7. Toolchain / verification commands

Kotlin (not Java app code), Java 17 toolchain, min API 29, compile/target 36. Versions are authoritative in `android/gradle/libs.versions.toml`: Gradle 8.13, AGP 8.13.0, Kotlin 2.2.20, Compose BOM 2025.09.01, Room 2.8.3, SQLCipher 4.20.0, SQLite 2.7.0, KSP 2.2.20-2.0.3, coroutines 1.8.1, serialization 1.7.3.

User-space Java/Android/Gradle are under `~/.local/share/expense-tracker-toolchain/`; source `ops/release/android-env.sh`. Node/npm are available; Deno/Supabase CLI and backend infrastructure have not been set up.

Have the **verification agent**, not the implementation/test-writing roles, execute:

```sh
source ops/release/android-env.sh
python3 ops/release/check-prototype-boundary.py
python3 ops/release/check-room-schema.py
(cd android && ./gradlew --no-daemon --max-workers=2 \
  :core-model:test :core-data:testDebugUnitTest :core-data:assembleDebugAndroidTest \
  :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease)
git diff --exit-code -- android/core-data/schemas
```

Wrapper distribution is checksum-pinned. Earlier GitHub/Gradle HTTP 504s were external bootstrap failures; workflow now has bounded retries/cache and latest CI is green. An existing checksum-verified installed Gradle 8.13 is also at `~/.local/share/expense-tracker-toolchain/gradle/gradle-8.13/bin/gradle`. Do not silently change versions/providers/mirrors to bypass failures. Use `--write-locks` only for deliberate reviewed dependency/schema work, then repeat locked checks.

Never run `connectedDebugAndroidTest` or ADB installs as part of routine host verification while phone tests remain deferred.

## 8. Three-agent workspace / Git workflow

[Workflow rules](ops/runbooks/development-agents.md) are checked in. Actual delegation used separate **Pi CLI subprocesses**, not a pretend built-in subagent tool. Reuse configured authorized model/auth; never print credentials. Read the installed Pi CLI/subagent documentation before changing this harness workflow.

Local worktrees at handover (all clean):

| Role | Path | Current branch/state |
|---|---|---|
| Coordinator | `/home/dishita/expense-tracker` | `main` |
| Implementation | `/home/dishita/expense-tracker-agents/implementation` | `agents/settings-budget-implementation` |
| Test writer | `/home/dishita/expense-tracker-agents/tests` | `agents/settings-budget-tests` |
| Verifier | `/home/dishita/expense-tracker-agents/verification` | detached at last main checkpoint |

Implementation/test branches contain their original commits; main has reviewed cherry-picks. **Do not re-merge those branches wholesale.** For another batch, check every worktree for changes and create fresh role branches from current main; pin final verifier checkout to the integrated commit. Source-only agents never run tests. Verifier never repairs failing tests/code; route findings back and rerun.

Same-machine private handoff material (ignored, not available from a fresh clone):
- `ops/private/agent-team/rules-storage/`
- `ops/private/agent-team/settings-budget/`

These contain task contracts, role reports, session directories and execution logs. Public verification summaries contain the durable evidence. All delegated jobs for these batches finished. **Old PID files are stale; do not kill processes using them.** No new jobs are intentionally left running for this handover.

A prior accidental editor undo reverted the billing-approval checklist. It was restored precisely, with no code loss; don't treat that as an approval reversal. Check saved diffs before restoring anything, and never reset unrelated/user edits wholesale.

## 9. Next-session priorities

1. Confirm this handover, latest Git/CI, and the user's requested pause. Clearly explain that packages 0/1 are not complete and some package-2 work already exists.
2. Audit/finish missing package-1 items within approved scope: local Supabase tooling/reset/migrations, non-billing backend/contract scaffolding, staging prerequisites/deployment and relevant validation. No staging project, web app, `supabase/`, `contracts/openapi.yaml` or fixture tree currently exists. Do not claim those tasks passed because Android CI is green.
3. Resolve owner-dependent package-0 blockers: correct Play account setup before fee payment, domain/production identity/signing, SMS declaration and actual Play-track tests. Use the existing readiness/checklist rather than inventing successful gate evidence. Budget/spend approval remains separate.
4. Before commerce SQL/API implementation, replace the explicitly superseded Razorpay-specific contract with verified Play-specific design. Model approval is already recorded; don't ask the owner to approve ₹499/free install again unless proposing a real change.
5. **Ask before resuming/advancing package 2 or changing sequence.** Remaining engine tasks include supported-bank synthetic parser fixtures, provenance/HMAC observations, conservative dedup, gated receiver/listener/history processing and review workflows. Don't wire dormant storage to real alerts before activation, valid verified lease, source consent and permission gates exist.
6. Actual Home/Personal feed/Review UI belongs to package 3; nothing here says it is complete. A synthetic screen preview ahead of sequence would require the owner's approval, not a silent reprioritization.

Suggested first message for a new session:

> “I read HANDOVER.md and the specifications. The Android prototype/CI and partial local-engine storage are built; packages 0/1 still have outstanding external/staging/contract work. I will preserve that code and stay at the requested handover boundary. Shall we address the remaining package-1 prerequisites before resuming package 2?”
