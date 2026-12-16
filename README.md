# Companion

A texting companion that runs fully on your phone. `www/` is the web app, `android/` wraps it as an APK.

## Build and install
1. Put this folder in a new GitHub repo (branch `main`).
2. Open the repo's Actions tab. The "Build APK" workflow runs on every push. Run it by hand with "Run workflow" if needed.
3. When it finishes, open the repo's Releases page on your phone, download `Companion.apk`, install it (Android asks you to allow installs from your browser once).
4. In the app: Settings > Brain > pick a model > Download and load (use Wi-Fi, 1 to 2.5 GB).

## Updating
Push a change to `main`. A few minutes later a new release appears. In the app: Settings > Data > App updates > Check for updates > Install. The app also checks once a day and shows a banner. Your chats and memory stay.

## Notes
- Every build is signed with the same key (`android/app/companion.keystore`), which is what lets Android accept updates over the installed app. Keep the repo private or treat the key as non-secret.
- Changes to `www/index.html` are the usual way to change the app.
