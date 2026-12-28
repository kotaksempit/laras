# Todo

Open after merging `feat/gbx-100` (25 December 2026).

## 1. Outdoor walk with the GBX-100, about 10 minutes

Checks the alert, the lap, the distance and the pace graph.

Before the walk, in the app under `runs › settings`:

- [ ] `record path` on
- [ ] `auto lap` on, with 0.5 km
- [ ] under `alerts`: `time 1`, once, at 5 minutes
- [ ] clear the app from the recents

On the walk:

- [ ] start the workout on the watch and walk at least 0.5 km
- [ ] pause once for about 20 seconds
- [ ] end the workout and save it on the watch

Afterwards:

- [ ] did the alert come at 5 minutes, with sound or vibration?
- [ ] did the watch show a lap at 0.5 km?
- [ ] compare distance and time on the watch with the run in the app
- [ ] look at the pace graph in the app
- [ ] optional: upload the run to Strava with `save file`

## 2. The MTG-B4000, once it is paired here

Design: `docs/superpowers/specs/2026-12-25-mtg-b4000-features-design.md`. Part 1, each from the app, then look at the watch:

- [x] the battery shows as many bars as Casio's app did
- [x] `timer`: 5 minutes, 24 hours and 11 minutes, read back from the watch
- [ ] `timer`: a new length while it runs
- [x] `button sound`
- [x] `light`: 1.5 s and 3 s
- [x] `connection`: 10 minutes, still there after the next connection
- [x] summer time on and off, for home and for the world city; the time stays right after another sync
- [x] `main dial` to `world` and back to `home`
- [x] `main dial` to `world`, then connect again: it stays, with the right time
- [x] the same swap with the watch's own button (hold A for 3 seconds, in calendar mode), then connect: the app shows it and does not undo it

On the GBX-100, not seen in any recording:

- [x] summer time `on` for home: the watch goes an hour ahead at once; back to `auto`, and it is right again
- [ ] the same for its world city

And the MTG's phone finder:

- [x] the watch rings the phone with the chosen tone (28 Dec, the GBX-100 too)
- [x] it also rings with the app closed and the phone muted
- [x] let the MTG ring the phone, then press any button on the watch: does the phone stop?
- [x] once more, without pressing anything: does it ring for about 35 seconds?

Part 2, `status` on the MTG's page:

- [x] connect with the button: the log line `status: saved` appears, and the page no longer says "read the next time the watch connects"
- [x] read once more: the bars stay, though the watch has emptied its log
- [ ] leave the watch by a window or wear it outside for a few hours: the bar for that day grows (one step every 8 hours: 8 am, 4 pm, midnight)
- [ ] after a night: the log was read by itself, once that day
- [x] `check now`: says "too early" with the number of days
- [ ] the self check's first result, after 30 days
- [ ] `radio signal`, if there is ever one to receive

Part 3, `settings › MTG-B4000 › hands`, looking at the watch, with a battery of 3 bars or more:

- [ ] does the small dial stay right? On 26 December it was 3 h 44 min ahead, with a low battery; its place was off by that much and was put right on 28 December. None of the steps of the 26th did it again, so the cause is not known. Compare it with the world time now and then
- [x] `world time`: both hands go to 12; `+1` and `−1` move them there and back; `done`, and the small dial shows the right time
- [x] `+10` and `−10`: ten minutes there and back (single steps were seen with Casio's app, these were not)
- [x] `mode hand`: goes to 12; `+1` and `−1`; `done`, and it points to the day again
- [x] `date`: `+ a little` and `− a little`; then `+1 day` and `−1 day`; `done`, and the date is right
- [x] `home time`: the large hands turn, "the hands are in place" after up to a minute (39 seconds on 26 December), and the time is right
- [x] close the app with a hand out: the hands go back before the connection ends
- [x] `−1 day` three times, quickly: 25 seconds for the first, 47 for the other two together, and no error (the app gave up after 30 before)
- [x] switch Bluetooth off with a hand out: the watch puts its hands back by itself

## 3. Quick checks on the phone

- [ ] drag timers into another order with a finger
- [ ] change several units quickly, one after the other
- [ ] compare sunrise, sunset and moon with the watch
- [ ] `sync now`, and changing the world city
- [ ] delete a day in `steps`
- [ ] Samsung Health shows the short walk of 24 December only once

## 4. Several watches

- [ ] on the Fold after the update: both watches sync, and steps, runs, timers and pictures are still there
- [ ] `forget` the MTG-B4000 and add it again: does it come back with its name and picture? (only if its Bluetooth address stays the same)
- [ ] pick a watch in `add watch` that is paired already: "already paired as …", and nothing else changes
- [ ] with a second GBX-100, if there ever is one: both connected at once, and what Android's list shows for two watches of one name

## 5. New run settings on the GBX-100

- [ ] each one is kept by the watch: lap screen, monthly distance and time, the goal it shows, an alert after more than 2 hours
- [ ] `lap screen`: what stands below the lap time after a lap, with `split time` and with `distance`
- [ ] `on the watch`: its screen shows the distance goal or the time goal
- [ ] the watch keeps values that could not be set before: minutes such as 1 h 7 min, laps such as 1.2 km
- [ ] the number of the monthly distance when `distance` is set to miles: does the watch convert it?

## Left as they are


- Changing units on the watch and correcting a value by exactly one step in the same visit: looks the same as rounding, so the app undoes the correction.
- `forget` also removes the phone's Bluetooth pairing, so that pairing again works. Casio's app on the same phone may then have to pair again too.

## Next, each on its own branch

- [x] several watches, also two of the same model (`docs/superpowers/specs/2026-12-25-several-watches-design.md`)
- [x] the MTG-B4000 in full (`docs/superpowers/specs/2026-12-25-mtg-b4000-features-design.md`): settings, watch status, adjusting the hands; what is still to be checked is in section 2
- [x] phone notifications on the GBX-100, what is still to be checked is in section 6: calls, choice of apps, always or except when training, sounds and vibrations each all on, all off or custom (calls, other, calories, time, auto lap, auto pause, alarms, timer), direction of the letters, order of the CJK fonts

## 6. Notifications on the GBX-100

- [ ] a message shows on the watch, with the right name, text and time
- [x] read or swipe it away on the phone: it goes from the watch
- [ ] the same with Bluetooth off, then on again: it goes after connecting
- [ ] restart the phone with messages on the watch: does the watch still have them, and do they still go when read?
- [x] a call shows on the watch as soon as the phone rings, and a missed call is listed (Samsung's phone app)
- [x] a call answered on the phone is off the watch's list; its screen stays for about 30 s, which is the watch
- [x] a call the owner makes does not show on the watch
- [x] a call while the phone is on vibrate (takes 2 to 3 s)
- [ ] several at once: only the newest pops up
- [ ] another message in the same chat: replaces the first one
- [ ] emojis, Malay and Chinese letters: which ones does the watch draw?
- [ ] a run with `during a run` on `hide`: nothing comes, and all of it afterwards
- [ ] turn notifications off and on with the buttons of the watch: the app shows it
- [ ] `clear the watch`
- [ ] sound for calls only, vibration for all: does the watch do that?
