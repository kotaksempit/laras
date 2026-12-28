# The promo video

A one-minute film about Laras, 1920×1080, made with [HyperFrames](https://hyperframes.heygen.com): each scene is a page of
HTML that is turned into video frame by frame. What each scene shows, what was decided and what is weak is in
[`REVIEW.md`](REVIEW.md).

```sh
tools/promo-video/setup.sh                          # once: copies the app's font here, says which sounds are missing
cd tools/promo-video
npx hyperframes@0.10.46 preview                     # opens the editor
npx hyperframes@0.10.46 check                       # looks for mistakes
npx hyperframes@0.10.46 render -o renders/laras-promo.mp4
```

## What is where

| | |
| :--- | :--- |
| `index.html` | The order and length of the scenes, the music and the sounds |
| `compositions/` | One file a scene. Its words are at the top of the file, as `data-composition-variables` |
| `assets/screens/` | Screenshots of the app with invented data, taken on an emulator |
| `assets/watches/` | Casio's product pictures of the two watches, as the app fetches them from casio.com |
| `tools/` | What makes the screenshots |

Not kept in git: the sounds, the copy of the font, the rendered video, and what HyperFrames keeps for itself.

## A new screenshot

The pages are the real app, Laras Dev, on the `nx_foldcover` emulator set to the shape of a phone, with invented data: an
owner near Kuala Lumpur with both watches, on Sunday 27 December 2026 at 19:20.

```sh
./gradlew :app:assembleDebug
emulator -avd nx_foldcover -port 5590 -no-window -no-audio -no-boot-anim -no-snapshot-save &
tools/promo-video/tools/emulator.sh up              # phone shape, clock, Laras Dev with the data of tools/make.py
tools/promo-video/tools/ui.py tap tide wait 2 shot tide-a     # taps the word `tide`, waits, saves tools/shots/tide-a.png
tools/promo-video/tools/emulator.sh down            # removes Laras Dev, undoes size and clock, shuts the emulator down
```

`ui.py` also knows `swipe left|right|up|down`, `back` and `texts`, which lists what is on the page and where. A picture goes
into `assets/screens/` as lossless WebP. A scene hides a graph behind a black `cover` until it is drawn, at the graph's place
in the screenshot × 0.375: when a page's layout changes, those places change with it.

## Sound

The music and the two sounds are from HeyGen's catalog, found with HyperFrames' `media-use` while signed in. They are not in
git, as they are not ours to pass on. To get them again:

```sh
npx hyperframes@0.10.46 media-use resolve --type bgm --intent "clean minimal tech background music, light percussion, confident, long version" --project .
npx hyperframes@0.10.46 media-use resolve --type sfx --intent "soft short whoosh swipe" --project .
npx hyperframes@0.10.46 media-use resolve --type sfx --intent "soft ui tap click, subtle" --project .
```

Each prints where it saved the file, under `.media/`. Copy them to `assets/audio/music.wav`, `whoosh.mp3` and `tap.mp3`. The
film was cut to that music, 60 seconds at 125 beats a minute: with another track the scenes still play, but no longer land on
its beats. The catalog's numbers of the three: music `f30e13010e94495bb32c91619cd5ebab`, whoosh `f21dfc942d4165a2`, tap
`4558aa1365870399`.
