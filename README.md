# Pasal Khata

A shop bookkeeping app for Android: sales with pack prices, udharo (customer credit) with family members, suppliers and purchase orders, cash / wallet / bank, stock with margins, and reports exportable as image, PDF or CSV. English and Nepali.

All data is stored **on the phone** (app storage, included in Android's automatic backup). Use **Hisab → Backup** to save copies, and **Restore from backup file** to move data to a new phone.

## Download

Get the latest `pasal-khata-x.y.z.apk` from [Releases](../../releases/latest) and open it on the phone (allow "Install unknown apps" when asked).

## Updates

The app checks this repository's latest release a few seconds after it opens, and from **Hisab → Backup → Check for updates**. When a newer version exists it shows **Update**, downloads the APK and opens the installer. Data is kept, because every release is signed with the same key.

## Publishing a new version

1. Change the web app in `app/src/main/assets/www/` (mainly `index.html`).
2. Commit to `main`. Each push builds a test APK (Actions → the run → Artifacts).
3. Publish a release: GitHub → Releases → **Draft a new release** → tag `v1.0.1` (new tag on `main`) → **Publish release** (or push the tag with git).
   GitHub Actions builds the APK and publishes it as release **v1.0.1**; installed apps then offer the update.

Version numbers must go up (1.0.0 → 1.0.1 → 1.1.0 …).

## Layout

- `app/src/main/assets/www/index.html` — the whole app UI (same page as the claude.ai artifact)
- `app/src/main/assets/www/pk-native.js` — Android bridge: on-phone database, file saving/sharing, restore, updates
- `app/src/main/java/np/pasalkhata/app/MainActivity.java` — WebView host, storage, downloads, update installer
- Signing key: kept out of the repo, in the `KEYSTORE_BASE64` and `KEYSTORE_PASSWORD` Actions secrets. **Keep a copy**: a different key makes updates fail to install over the old app.
