# Discold
**Your Games, Your Presence.**

Android app (Kotlin) that tracks which of your chosen games you are playing and shows it on your Discord profile, like on PC.

## Features
- **Discord presence:** "Playing <game>" with the game's icon, today's playtime for that game and a running timer. Sent through the Discord app on the same phone, with no login and no token.
- **Game tracker:** with Usage Access it detects when a game you switched on is open and records the session, also in the background. Short gaps are merged, and it catches up if the phone stopped the tracker for a while.
- **Home:** live timer, today / this week / games count, recent sessions, "Copy status text", pause and resume.
- **Games:** search, filters (All / On / Suggested) and a switch per app.
- **Stats:** day, week and month charts with per-game totals.
- **Appearance:** your own profile photo and wallpaper (presets or your photo, with a darkness slider).
- **Settings:** minimum session, gap before a session ends, tracking notification, permissions check, CSV export, clear history.
- Everything stays on the phone.

## How the Discord part works
Discold uses the Discord Social SDK (Rich Presence through the installed Discord app). The Discord application ID is built in. The game title and icon come from the open app; the icon is looked up on Google Play, and games that are not on Google Play use the cover image of the Discord application.

## Build
GitHub Actions builds a signed release APK on every push to `main` and publishes it on the **Releases** page.
The Discord Social SDK is not part of the source. The workflow downloads it from the link in the `DISCORD_SDK_URL` secret. Without that secret the app still builds, just without Discord presence.

## Safety
Never paste a Discord user token anywhere. Self-bots are against Discord's rules and this app does not use them.
