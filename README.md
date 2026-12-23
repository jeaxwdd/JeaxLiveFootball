<div align="center">

<img src="media/banner.png" width="100%" alt="Live Football: tracks players and the ball, and shows where it will land">

<br><br>

**Point your Android phone at a football pitch.**<br>
Live Football follows the players and the ball in real time and draws where the ball will come down.<br>
The AI runs on the phone. Camera images never leave it.

<br>

<a href="https://github.com/jeaxwdd/JeaxLiveFootball/releases/latest/download/LiveFootball.apk"><img src="https://img.shields.io/badge/Download_APK-Android_10%2B-C8FF3D?style=for-the-badge&logo=android&logoColor=white&labelColor=0A100D" alt="Download the APK for Android 10 or later" height="44"></a>
&nbsp;
<a href="https://jeaxtech.org/apps/livefootball"><img src="https://img.shields.io/badge/Website-jeaxtech.org-C8FF3D?style=for-the-badge&labelColor=0A100D" alt="Live Football on jeaxtech.org" height="44"></a>

<br>

![Version](https://img.shields.io/badge/version-2.2-C8FF3D?labelColor=0A100D)
![Kotlin](https://img.shields.io/badge/Kotlin-Jetpack_Compose-7F52FF?logo=kotlin&logoColor=white&labelColor=0A100D)
![AI](https://img.shields.io/badge/AI-YOLOX_on_LiteRT-FF6F00?labelColor=0A100D)
![Languages](https://img.shields.io/badge/languages-20-29B6F6?labelColor=0A100D)
[![License](https://img.shields.io/badge/license-AGPL--3.0-29B6F6?labelColor=0A100D)](LICENSE)
![Price](https://img.shields.io/badge/price-free,_no_account-F4F7F2?labelColor=0A100D)

<br>

<img src="media/landing.gif" width="820" alt="A ball in the air on a night pitch. The app circles the ball and shows a green pole on the grass with the seconds left until it lands">

<sub>Real app output, recorded on a phone. The pole marks the landing spot, with the seconds left and the distance from you.</sub>

</div>

## Contents

[What it does](#what-it-does) · [Screens](#screens) · [Install](#install) · [How to use it](#how-to-use-it) · [How it works](#how-it-works) · [Performance](#performance) · [Limits](#limits) · [Build from source](#build-from-source) · [Privacy](#privacy) · [FAQ](#faq) · [Credits](#credits) · [License](#license)

## What it does

<img src="media/tracking.gif" width="100%" alt="Five-a-side players with coloured rings under their feet, speed labels, a ring around the ball and a radar in the corner">

**On the pitch**

| | |
|---|---|
| **Landing spot** | A pole on the grass where a ball in the air will come down, with the time left and the distance |
| **Ball marker and trail** | A ring on the ball and a thin line behind it, including in the air |
| **Player rings** | A ring under every player in the colour of their kit; the two teams are told apart by shirt colour |
| **On ball** | Shows who has the ball |
| **Speed** | Running and shot speed in km/h or mph (estimates) |
| **Radar** | Top view of the players and the ball around you |
| **Pass lines and team shape** | Who can be passed to, and how each team stands |
| **Referee aids** | Offside line, 9.15 m wall distance, whistle, goals, cards and match clock |
| **Replay** | The last 8 seconds in slow motion, with every marker |
| **Photo and video** | Save the picture with the markers to your gallery |

Every layer and every button can be hidden on its own, or all buttons at once.

**Three ways to analyse**

- **Live match:** from the touchline with the camera
- **From the TV:** point the phone at a match on screen
- **Video:** open a match video from your gallery

You can also watch a simulated demo match, from any camera angle, to learn the screen without a pitch.

**Match centre**

- Live scores, fixtures, results, tables, line-ups, events and statistics
- Search across more than 700 competitions and 9,000 teams, down to amateur and lower leagues
- Follow teams and matches, and get an alert with a goal sound
- Football news in your own language

## Screens

<table>
<tr>
<td width="25%"><img src="media/home.webp" alt="Home screen with Live match, From the TV, Video, Watch a match and Match centre"></td>
<td width="25%"><img src="media/scores.webp" alt="Match centre with live scores and the day's fixtures"></td>
<td width="25%"><img src="media/leagues.webp" alt="List of leagues grouped by country"></td>
<td width="25%"><img src="media/settings.webp" alt="Settings with 20 languages, screen orientation and detection sensitivity"></td>
</tr>
<tr align="center">
<td><b>Home</b></td>
<td><b>Match centre</b></td>
<td><b>Leagues</b></td>
<td><b>Settings</b></td>
</tr>
</table>

<img src="media/night.webp" width="100%" alt="Night match: a ball in the air above two players, landing in 0.4 seconds, 13 metres away">

**[Watch the demo video](media/demo.mp4)** (16 seconds)

## Install

1. On your phone, download **[LiveFootball.apk](https://github.com/jeaxwdd/JeaxLiveFootball/releases/latest/download/LiveFootball.apk)** (54 MB).
2. Open the file. If Android asks, allow installing unknown apps.
3. Open **Live Football** and allow the camera. Allow notifications if you want goal alerts.

| | |
|---|---|
| **Android** | 10 or later |
| **Phone** | 64-bit; a GPU supported by LiteRT gives the best speed |
| **Internet** | Only for the match centre. Tracking works offline |

## How to use it

1. Stand on the touchline, hold the phone sideways and tap **Live match**.
2. Keep the pitch in view. Rings appear under the players and around the ball.
3. When the ball goes up, look for the green pole: that is where it should land.
4. Use the icons at the top right for the whistle, the match panel, the layers and hiding the buttons.

**Tips**

- A higher place and a steady hand help more than zoom.
- If players are missed, raise **Player sensitivity** in Settings. If rings appear on nothing, lower it.
- If distances look wrong, set **Camera height** to the height you hold the phone at.

## How it works

```mermaid
flowchart LR
    A[Camera or video] --> B[YOLOX detector<br/>LiteRT, GPU]
    A --> C[Optical flow<br/>and motion]
    G[Phone sensors] --> D
    B --> D[Tracker<br/>players and ball]
    C --> D
    D --> E[Ballistic fit<br/>landing spot]
    D --> F[Markers, radar,<br/>speed]
    E --> F
```

- **Detection.** YOLOX finds the players and the ball. The app ships three sizes (nano, tiny and small) and picks one that your phone can run smoothly.
- **Between detections.** Optical flow moves every marker with the picture, so rings stay on their player while the detector works.
- **Ball in the air.** A small, blurred ball is easy to lose. The app also looks for a ball-sized object that moves differently from the background and checks that spot again up close.
- **Landing spot.** The path is fitted to the physics of a flying ball. The pole appears only when the fit is good enough.

## Performance

Measured on a mid-range Samsung Galaxy A17 5G with 1080p match video:

| | |
|---|---|
| **Screen** | 41 to 59 FPS |
| **Memory** | About 260 MB |
| **Ball marked while in the air** | 90% of frames in our three test clips (57% in version 2.1) |
| **Landing spot shown during flight** | 63% of frames in the same clips (34% in version 2.1) |

## Limits

Live Football is an aid, not a certified refereeing system.

- The figures above come from recorded clips. The live camera has not been measured on a full-size pitch yet.
- The pole appears after the ball has travelled a little, so very short flights may not get one.
- A hard shot from close range can be missed, and the ball ring can jump to the wrong spot for a moment.
- Speed, distance and the offside line are estimates from one camera.
- Teams with similar kits can be mixed up.
- Screen recordings have no sound.

## Build from source

You need JDK 17 or later and the Android SDK (platform 36). The models are in the repository.

```bash
git clone https://github.com/jeaxwdd/JeaxLiveFootball.git
cd JeaxLiveFootball
./gradlew :app:assembleRelease        # app/build/outputs/apk/release/app-release.apk
./gradlew :app:testDebugUnitTest      # tests for tracking, flow and landing maths
```

Set `ANDROID_HOME`, or write `sdk.dir=...` in `local.properties`. The build is signed with your own debug key, so uninstall the released app before you install your build.

| File | Job |
|---|---|
| `Vision.kt` | Loads YOLOX on LiteRT and reads players and the ball from a frame |
| `Flow.kt` | Optical flow, camera motion, and the search for a small moving ball |
| `Tracker.kt` | Players, teams, ball, possession |
| `Geo.kt` | Pitch geometry and the ballistic fit for the landing spot |
| `Engine.kt` | Connects camera, sensors, detector and tracker; keeps the replay |
| `ArView.kt` | Draws the markers, the radar and the landing pole |
| `Foot.kt`, `FootUi.kt`, `Alerts.kt` | Match centre and goal alerts |
| `Sim.kt` | The simulated demo match |

All of them are in `app/src/main/java/com/hakemgozu/app/`. Code comments are in Turkish.

## Privacy

- Camera images and videos are processed on the phone and are never uploaded.
- No account, no ads, no analytics.
- The match centre loads scores, team badges and news from public sources. Those services see your IP address, as with any website.
- Favourites and settings stay on the phone.

## FAQ

<details>
<summary><b>Is there an iPhone version?</b></summary>
<br>
No, it is an Android app.
</details>

<details>
<summary><b>Why is it not on Google Play?</b></summary>
<br>
It is distributed as an APK for now. Android may warn you about installing from outside the Play Store.
</details>

<details>
<summary><b>Is the source code here?</b></summary>
<br>
Yes, the whole app is in this repository. See <a href="#build-from-source">Build from source</a>. It is open source under the <a href="LICENSE">AGPL-3.0</a>.
</details>

<details>
<summary><b>How does it know which team a player is on?</b></summary>
<br>
It groups players by the colour of their shirts. If the two colours are the wrong way round, tap <b>Swap team colours</b> in the match panel.
</details>

<details>
<summary><b>How do I check the download?</b></summary>
<br>
SHA-256 of LiveFootball.apk 2.2:

`4af98f4479121b6dc68d193d783789d9c17246cf2f961fbdf1a94b90ec3253d3`
</details>

## Credits

- Detector: [YOLOX](https://github.com/Megvii-BaseDetection/YOLOX) by Megvii, [Apache-2.0](licenses/YOLOX-Apache-2.0.txt); converted to LiteRT format
- Runtime: [LiteRT](https://ai.google.dev/edge/litert) by Google, Apache-2.0
- Font: [Barlow](https://github.com/jpt/barlow), [SIL Open Font License 1.1](licenses/Barlow-OFL-1.1.txt)
- Match data: Mackolik, ESPN, TFF and OpenLigaDB
- Football clips in the demo: [Mixkit](https://mixkit.co/free-stock-video/), Mixkit Stock Video Free License

Team and league names and badges belong to their owners. Live Football is independent and is not made or endorsed by them.

## License

Copyright (C) 2026 JeaxTech

Live Football is free software under the [GNU Affero General Public License v3.0](LICENSE). You may use, study, change and share it. If you distribute a changed version, or let people use it over a network, you must offer them its source code under the same licence.

YOLOX and Barlow keep their own licences, in [`licenses/`](licenses).

<div align="center">
<br>

Made by **[JeaxTech](https://jeaxtech.org)**

</div>
