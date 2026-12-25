<p align="center">
  <img src="assets/wolfrium-banner.png" alt="Wolfrium — Beta available now" width="100%">
</p>

<p align="center">
  <img src="assets/wolfrium-logo.png" alt="Wolfrium logo" width="120">
</p>

<h1 align="center">Wolfrium</h1>

<p align="center">
  <b>WOLF RPG emulator / player for Android.</b> Play <b>WOLF RPG Editor</b> (ウディタ) games natively on your phone.<br>
  No Windows emulation, no containers, no setup. A faster alternative to Winlator.
</p>

<p align="center">
  <img alt="Status" src="https://img.shields.io/badge/status-beta-orange">
  <img alt="Android" src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="WOLF 1 and 2" src="https://img.shields.io/badge/WOLF%201%20%26%202-best%20support-green">
  <img alt="WOLF 3" src="https://img.shields.io/badge/WOLF%203-in%20development-yellow">
</p>

---

## What is it?

Wolfrium lets you **play WOLF RPG games on Android**. It is an engine written from scratch in Java for Android. It reads a WOLF RPG game's data (maps, databases, common events, pictures, sound) and runs it directly on your phone. Open the game's folder, Wolfrium adds it to your library, and you play.

This is an unofficial fork of [JeremyDaaxel/wolfrium](https://github.com/JeremyDaaxel/wolfrium), with custom on-screen buttons, touch controls, display settings, plugins and fixes.

## Download

Get the latest APK from [**Releases**](https://github.com/notsonata/wolfrium/releases).

## Compatibility

| WOLF RPG Editor version | Status |
|---|---|
| **WOLF 1.x** | 🟢 Best support: many games play well, though there can still be bugs |
| **WOLF 2.x** | 🟢 Best support: many games play well, though there can still be bugs |
| **WOLF 3.x** (Pro included) | 🚧 In development: some games start and play, but there are more differences |

Every engine behaviour is compared against the original PC `Game.exe`. It is still a beta: if a game behaves differently than on PC, that is a bug to fix.

## Why not Winlator?

Winlator (and similar apps) run the Windows `Game.exe` inside an emulated Windows. It works in some cases, but at a cost:

| | **Wolfrium** | **Winlator** |
|---|---|---|
| Time to the title screen | Seconds | Over a minute, after installing Windows and creating a container |
| Controls | Touch buttons designed for WOLF | The screen acts as a mouse; in WOLF games many keys (confirm, cancel) never reach the game |
| Memory | A regular app | A whole emulated Windows; leaves the phone almost out of RAM |
| GPU | Any Android phone | Fine on Adreno; frequent problems on Mali |
| Japanese file names | No problem, the data is read directly | Not supported by the official build: broken text or the game won't start |
| Setup | None | Drivers, containers, control profiles… |
| Performance | ~60 fps in heavy WOLF 3 games on a mid-range phone | Depends on x86 emulation |

## Features

- Game library with covers.
- Imports unpacked game folders, including encrypted `.wolf` archives.
- Save files that work with each game's own save system.
- Linked to the game's folder: saves you add, replace or delete in its `Save` folder change in the game when you open it, and the ones you make are written there, in Wolfrium's own format.
- Configurable touch gamepad and keyboard support.
- Full-screen scaling, composed at the game's original resolution.
- English and Spanish interface.
- **Check game**: finds what would stop a playthrough before the story gets there.

## Check game

The first time a game is opened, Wolfrium reads every event command in the background and writes `check.txt`: what Wolfrium cannot run yet, and mistakes in the game itself (missing files, labels or common events). It does not touch the game being played. It runs again after an update of the app, the game's data or its plugins, or from **Tools › Check game**. **Save log** includes the report.

## Plugins

A plugin changes how one game looks or reads without touching the game's own files. It is a `.zip` with a `plugin.json` and, if it replaces pictures or sounds, a `Data` folder laid out like the game's. Install it from the library: tap the game, then **Plugins**.

```json
{
  "id": "my-plugin",
  "name": "My plugin",
  "version": "1.0",
  "priority": 0,
  "text": { "ゴールド": "Gold" },
  "textRegex": [{ "find": "(\\d+) Yen", "replace": "$1 G" }],
  "config": { "fonts": ["Inter"], "lineSpacing": 4 }
}
```

- Only `id` is required (lowercase letters, digits, `.`, `_`, `-`).
- When two plugins change the same thing, the higher `priority` wins.
- `config` accepts `fonts`, `lineSpacing`, `textPadding`, `textCodePage`, `playerVersion` and `moveSpeeds`.
- Maps, events and databases cannot be replaced: they are converted when the game is imported.
- Changes apply the next time the game is opened.

## Requirements

- Android 8.0 or newer.
- The game files (Wolfrium does not include any games).

## Building

You need JDK 17, the Android SDK with platform 36 (`ANDROID_HOME`, or `sdk.dir` in `android/local.properties`) and Node.js 20+. From the `android/` folder, with the included Gradle wrapper (`gradlew.bat` in `cmd`, `.\gradlew` in PowerShell):

```sh
./gradlew :launcher:assembleRelease
```

The APK ends up in `android/launcher/build/outputs/apk/release/`.

The interface in `android/ui-web` is rebuilt with `npm` when its sources change. Add `-PskipUi` to use the already built one, which does not need Node.

Tests:

```sh
./gradlew :launcher:testDebugUnitTest
```

## Project layout

| Folder | Contents |
|---|---|
| `android/app` | The engine (event interpreter, maps, pictures, audio) |
| `android/launcher` | The Wolfrium app: library, import, link to the game's folder and settings |
| `android/ui-web` | Library interface |
| `android/engine-assets` | Fonts and interface packaged into the app |

## FAQ

**How do I play WOLF RPG games on Android?**
Install the Wolfrium APK from [Releases](https://github.com/notsonata/wolfrium/releases), copy the game's folder to your phone and open it with **+ Open folder**.

**Is Wolfrium a WOLF RPG emulator?**
Not exactly. Emulators like Winlator run the Windows `Game.exe` inside an emulated PC. Wolfrium is a native player: it reads the game's data and runs it directly, which is why it starts in seconds and runs at ~60 fps.

**Does it work with WOLF RPG Editor 3 / WOLF RPG Pro games?**
Partly. WOLF 1 and 2 games have the best support; WOLF 3 and Pro games are in development.

**Does it work with RPG Maker games?**
No. Wolfrium is only for games made with WOLF RPG Editor (ウディタ / WOLF RPGエディター).

**Can I use my PC saves?**
Yes, in beta. If the folder you import has a `Save` folder, its `.sav` files come with the game, and the game stays linked to that folder. A game imported by an earlier version is linked from its page: tap it and choose **Save folder**. To add single files, choose **Import PC saves**. Then load them from the game's own menu. Variables, databases, party, map position, music and pictures are restored; map events start again from their map. Saves of WOLF Pro games with their own encryption are not supported, and the PC player cannot open the saves Wolfrium writes, so keep a copy of your PC saves if you go on playing there.

**A game stops with a warning, or freezes. How do I report it?**
Choose **Save log** in the warning, in the game's menu (**More**) or on the game's page in the library. On Android 10 or newer it is saved to `Download/Wolfrium` and you can send it from there; on Android 8 and 9 you choose where to send it. It holds the command that failed with its variables and texts (a name you typed in the game can be among them), the last steps of the game, what the app was doing if it froze, Android's record of the last times Wolfrium closed (Android 11 or newer), and your phone's model and Android version. Wolfrium never sends it by itself.

If the game freezes, wait about 15 seconds before closing it, so the log can record where. Then open Wolfrium again and choose **Save log** on the game's page.

## License

© 2026 JeremyDaaxel. All rights reserved.
WOLF RPG Editor belongs to SilverSecond / SmokingWOLF. Wolfrium is not affiliated with them and does not distribute any game.
