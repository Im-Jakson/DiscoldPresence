# Discold
**Your Games, Your Presence.**

Android app (Kotlin, no extra libraries) that tracks which of your chosen games you are playing.

## What works now (v0.2.0)
- Foreground tracker: with Usage Access it detects when a game you switched on is open and records the session.
- Home with a live timer, session history and a "Copy status text" button.
- Games list (search, per-app switch), Stats (day / week / month chart and per-game totals).
- Profile: your own photo and wallpaper, shown inside the app. Photos stay on the phone.
- Glass-style dark UI.

## Not included yet
Showing "Playing ..." on Discord. That needs the Discord Social SDK, your own Discord application ID, and a native bridge that has to be added and tested on a device. The SDK file must be downloaded by you from the Discord Developer Portal and is never committed to this repo (`app/libs/` is git-ignored).

## Safety
Never paste a Discord user token anywhere. Self-bots are against Discord's rules and this app does not use them.

## Download a test build
Open the **Releases** page and download the latest `Discold-v...-debug.apk`, or build it from the **Actions** tab.
