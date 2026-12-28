<p align="center">
  <img src=".github/readme/hero.webp" width="100%" alt="Laras, /la.ras/, Malay, from Javanese: harmony; things in tune with each other. A quiet companion for your G-Shock. Time, alarms, steps and runs, in one place. No account, and your data stays on your phone. For Android 13 and later, shown on two phones with the main page of a GBX-100 and of an MTG-B4000">
</p>

<p align="center">
  An Android app for Casio G-SHOCK watches, in place of Casio's own.<br>
  So far the <b>GBX-100</b> and the <b>MTG-B4000</b>, with more to come.<br>
  A personal project, not made or approved by Casio.
</p>

## Up and running without signing up

<table>
  <tr>
    <td width="33%" valign="top"><b>①&nbsp; Install the app</b><br>One app for all your watches. Get the APK from <a href="https://github.com/kotaksempit/laras/releases/latest">Releases</a>, or <a href="#build-it">build it</a>.</td>
    <td width="33%" valign="top"><b>②&nbsp; Pair your watch</b><br>The app says which button to hold. Then tap <code>pair watch</code>. No account, no sign-in.</td>
    <td width="33%" valign="top"><b>③&nbsp; Wear it</b><br>The GBX-100 stays connected. The MTG-B4000 connects by itself four times a day, or when you press its button.</td>
  </tr>
</table>

## What it does

<p align="center">
  <img src=".github/readme/pages.webp" width="100%" alt="Four pages of the app: the runs of a week, the steps of a day, the tide in Dover, and how much light the MTG-B4000 got">
</p>

- **Several watches:** swipe the main page to change the watch. Each keeps its own steps, runs and settings.
- **Runs:** distance, pace, laps and a pace graph for every run on the watch. The phone can record the path, and a run can be saved as a TCX file for other sports apps.
- **Steps:** every day hour by hour, against your goal.
- **Tides:** 3,500+ ports around the world. Find one near you or by name and send it to the watch.
- **Notifications and calls:** choose which apps get through. What you clear on the phone goes away on the watch too. If Android denies access, open its settings for Laras, tap the three dots, then *Allow restricted settings*: it blocks this for apps that are not from a store.
- **Timers:** save sets such as warm up, run and cool down, and send one to the watch with a tap.
- **Solar charge:** see whether the MTG-B4000 got enough light to keep its charge, when its time was last corrected, and what its self check says.
- **Hands:** put a hand of the MTG-B4000 right from the phone when it is off. The watch finds the place of its large hands by itself.
- **Phone finder:** let the watch ring your phone, even when the phone is muted. Pick the tone, and see which buttons to press on your watch.
- **Your watch, your picture:** put a photo of your own on the main page, or fetch one from casio.com.

## Supported watches

|  | GBX-100 | MTG-B4000 |
| :--- | :---: | :---: |
| Time sync, world time and summer time | ✓ | ✓ |
| Swap home and world time on the main dial | – | ✓ |
| Alarms | 4, with snooze | 1 |
| Timer | 5 in a row | 1 |
| Phone finder | ✓ | ✓ |
| Button sound | ✓ | ✓ |
| Light | 1.5 or 3 seconds, or by tilting the watch | 1.5 or 3 seconds |
| Battery level | – | 5 bars |
| Light it charged from, time corrections, self check | – | ✓ |
| Hands put right | – | ✓ |
| Tides | ✓ | – |
| Steps | ✓ | – |
| Runs, run screens, alerts and goals | ✓ | – |
| Notifications and calls | ✓ | – |

More watches are planned. These two were tried for real, as GBX-100NS-1 and MTG-B4000. What is still to be checked is in [`todolist.md`](todolist.md).

## Your data stays on your phone

- **No account and no server.** Steps, runs and paths are stored in the app, until you delete them.
- **Health Connect if you want it.** One switch sends steps and runs there, for Samsung Health and others to read.
- **Online for two things only:** watch pictures from casio.com, when you look for one, and once a day a look on GitHub for a newer version of the app.
- **Notifications are only passed on** to the watch. The app does not store or log what they say.

## Build it

The finished app is under [Releases](https://github.com/kotaksempit/laras/releases/latest), for phones with Android 13 or later. To build it yourself you need Android Studio with the Android 37 SDK.

```sh
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"   # on a Mac

./gradlew :app:installDebug        # builds "Laras Dev" and installs it on the connected phone
./gradlew :app:testDebugUnitTest   # runs the tests, no watch needed
```

If Gradle does not find the SDK, open the project in Android Studio once, or set `ANDROID_HOME`.

`./gradlew :app:assembleRelease` builds "Laras" itself, which sits beside "Laras Dev" with its own data. To sign it, put your key in `local.properties`, which git ignores:

```properties
release.storeFile=/path/to/your-key.jks
release.keyAlias=your-alias
release.password=your-password
```

Without these lines the release is built unsigned.

| Folder | What is in it |
| :--- | :--- |
| `app/…/protocol` | The messages of the watches, as plain functions |
| `app/…/ble`, `sync`, `service` | The connection, what is sent and read, and when |
| `app/…/data`, `health` | What is stored, and Health Connect |
| `app/…/tide`, `zone` | Tides, sun and moon; cities and summer time |
| `app/…/ui` | The pages, in Jetpack Compose |
| [`docs/protocol`](docs/protocol) | How the [GBX-100](docs/protocol/gbx-100-ble.md) and the [MTG-B4000](docs/protocol/mtg-b4000-ble.md) talk over Bluetooth |
| `tools/tides` | Makes the list of ports |
| `tools/readme-art` | Makes the pictures on this page |

The screenshots show invented data. The pictures of the watches are Casio's.

## AI-assisted development

Laras is developed with the help of [Claude](https://claude.ai), Anthropic's AI model. The code is written by Claude from the owner's requirements and feedback, then tried on the real watches.

## Credits

- [GShockAPI](https://github.com/izivkov/GShockAPI) by Ivo Zivkov, [better-tides-casio-gshock](https://github.com/MatthieuCresh/better-tides-casio-gshock) by Matthieu Cresh, [casio-gshock-bt-proto](https://github.com/dakk/casio-gshock-bt-proto) by dakk, and [Gadgetbridge](https://gadgetbridge.org), which helped to learn how the watches talk.
- Tides: the [Open Waters tide database](https://github.com/openwatersio/slackwater-database), with [TICON-4](https://doi.org/10.17882/109129) by Hart-Davis, Dettmering and Seitz (CC BY 4.0), Kartverket (CC BY 4.0) and NOAA. Place names: [GeoNames](https://www.geonames.org) (CC BY 4.0). Tides are not for navigation.
- Fonts: Urbanist by Corey Hu, Share Tech Mono by Carrois Type Design and Quantico by Matthew Desmond, all under the SIL Open Font License 1.1.

The full list and the license texts are in the app under `settings › about`.

## License

The code is under the [MIT License](LICENSE). It does not cover what comes from others: the fonts, the tide data and the place names have the licenses named above, and the pictures of the watches and Casio's list of cities (`app/src/main/assets/casio`) are Casio's.

Casio, G-SHOCK and the names of the watches belong to Casio Computer Co., Ltd.
