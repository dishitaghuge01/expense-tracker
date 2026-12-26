# Disposable Android prototype

Application ID: `dev.expensetracker.prototype`. Not a production identity. Google Play is now selected. This direct-install prototype does not qualify the Play launch gate.

## Scope (0.1.0)

- **Quick entry:** `QuickAddActivity` opens as a sheet over the current app. Amount, then tap a category to save, with a four-second undo. Note and date are optional.
- **Ways to open it:** its own “Add expense” launcher icon (for phone gesture settings), the Quick Settings tile, the home screen widget, and the button on the home screen.
- **Home:** month total, category totals and the list of entries. Tap an entry to edit or delete it.
- Expenses are stored in the encrypted database on the phone. No network access, sign-in, sharing or SMS reading.
- **Evening reminder:** optional and off by default. It is the only reason the app asks to send notifications, and it asks only when the reminder is turned on.

The earlier SMS permission check and fictional demo were removed with the 25 December 2026 scope change. They remain in Git history.

## Build

Requires Java 17, Android platform 36 and build-tools 36.0.0. From the repository root on the configured development machine:

```sh
source ops/release/android-env.sh
cd android
./gradlew :core-model:test :core-data:testDebugUnitTest :core-data:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleRelease :app:bundleRelease
```

The wrapper verifies the Gradle 8.13 distribution checksum. Versions are pinned in `gradle/libs.versions.toml`; dependency locking is enabled. Freeze the supported toolchain only after a clean CI build.

Debug APK: `app/build/outputs/apk/debug/app-debug.apk`. The release task checks optimized compilation but produces an unsigned APK: no production signing key is configured. `bundleRelease` also checks unsigned AAB packaging at `app/build/outputs/bundle/release/app-release.aab`; do not upload the disposable prototype to Play as the production app. Debug keys are disposable and must not become production keys. CI debug keys may differ between runners, so CI artifacts cannot establish same-key updates; use the same local debug key for repeated local prototype builds.

## Phone check

Install over USB with the owner present. This does not validate Google Play distribution.

1. Two icons appear: “Expense Tracker Prototype” and “Add expense”. No permission prompt appears unless the evening reminder is turned on.
2. Open “Add expense”. The keyboard is up with the amount focused. Type 45.50 and tap Groceries. The saved message appears, then the sheet closes and the previous app is still there.
3. Repeat and tap Undo. The entry is gone from the home screen.
4. Tap a category with no amount: it asks for the amount and saves nothing.
5. From the home screen set-up section, add the Quick Settings button. Open quick entry from it, unlocked and then from the lock screen.
6. Add the widget and open quick entry from it.
7. In the phone's own settings, assign a gesture to “Add expense”. Record the brand, model, OS version and exact menu path.
8. Edit an entry's amount, category and date, then delete it. The month total follows each change.
9. Force-stop the app, reopen it and confirm entries are still there. Time how long the first open takes.
10. Turn on the evening reminder, allow notifications and set a time a few minutes ahead. Close the app and turn the screen off. It appears within a few minutes and opens quick entry. Check it again the next evening and after a restart.
11. In the repeating expenses section, add one due today. It appears at the top of the home screen, and the quick-entry box shows “1 due”. Add it: the expense and total appear and the card goes. Check Change and Skip the same way, then delete the repeating expense; the added expense stays.
12. In the monthly limits section, set ₹100 for a category. Spending ₹80 gives one alert after about five seconds and ₹100 gives another; neither shows an amount or repeats. Reopen the limit and type: the old number is replaced. These alerts will not come again for that category this month, even if the expenses are deleted.
13. In the backup section, make a backup and save it to Downloads and to a cloud folder. Add another expense, then restore: a wrong password is refused, the warning counts what will be deleted, and only the backed-up expenses remain. Use made-up expenses only.
14. Export a month and then all months to Downloads. The warning about having no password comes first. Open the file in a spreadsheet app: the amounts add up to the total in the app, and ₹ and Indian-language notes are readable. Delete the files afterwards.
15. On a phone with a screen lock, close and reopen the app: it asks for a fingerprint or PIN. Cancel, and only the locked screen shows. “Add expense” still works from the tile, widget and locked screen. Unlock, leave for under a minute and return: no prompt. Leave for over a minute: locked again. Turning the lock off asks once more.
16. Open “Categories”. Add one and use it, rename one and see past expenses follow, hide one and see its past expenses keep it, then bring it back. A category with a repeating expense refuses to hide.
17. Check large text, a screen reader and rotation while typing.

Use made-up expenses for screenshots and bug reports.
