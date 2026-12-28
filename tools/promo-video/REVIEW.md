# Laras promo: review note

A 59.96 s film, 1920×1080 at 30 fps. Read this before changing anything. How to open, render and retake screenshots is in
`README.md`.

## What it is

One phone on a black stage, with the watch it belongs to large and soft behind the words. The phone's own main page is the
table of contents: a word of its menu flies out and becomes the title while the phone opens that page.

| From | Scene | What it shows |
| --- | --- | --- |
| 0 | `hook` | The title page, laid out as the owner's `a.png`: icon, "Laras" large and bold, how to say it and what it means, three lines; beside it two leaning phones with the main pages of both watches. The front phone then stands up straight and the GBX-100 comes up behind |
| 7.52 | `watches` | "Two series so far", GBX-100 and MTG-B4000, with more to come; one swipe to the MTG-B4000 |
| 11.4 | `time` | Home and world time; `world` on the main dial changes the large clock; the clock ticks |
| 16.68 | `status` | Enough light: a bar a day; then one swipe back to the GBX-100 |
| 21.44 | `tide` | Today's tide, a swipe to sunrise, sunset and moon, then the 5 nearest ports with `send` |
| 29.16 | `steps` | Today hour by hour; Health Connect |
| 33.96 | `runs` | Week, `month` up to the goal, one run with its pace; Health Connect; TCX file for Strava |
| 41.64 | `notifications` | The apps list with three apps switched off one after another |
| 46.44 | `grid` | Six boxes for the rest: alarms, timers, hands, your picture, phone finder, light & sound |
| 50.41 | `promise` | "No account. Your data stays on your phone." alone and large, with two facts under it |
| 55.21 | `end` | Icon put together, name, claim "Your G-Shock companion" (owner's words), link, note; a watch at each side |

Every scene but the first and the last three starts and ends on the same picture (the phone whole, on a main page), so the cuts
between them do not show. A scene whose length changes moves the start of all after it in `index.html`, and the sound effects.

## Decisions by the owner

- Simple: the app's pages and what one can do with them. No sign-up joke (Laras has a profile page of its own).
- The two watch pictures are used large behind the words and on the end card. The opening shows the app on two phones, not a watch (owner, 2026-12-28).
- "Two series so far" in place of "One app for all your watches".
- Small features as a grid of boxes before the end card.
- "No account, and your data stays on your phone" must not be only the small third line of the title page: it has a scene of its own (`promise`). To make room, phone finder went from a scene of its own into the grid (Claude's choice; `assets/screens/finder.webp` is still there).
- About 60 s. The music track is 60 s long, so the film cannot be longer without another track: a scene that grows needs another to shrink.
- The opening is a title page laid out as the owner's reference `a.png` (icon, name in bold, name lines, three sentences in sentence case ending "on your phone"). The owner's words for the name: "/la.ras/ · Malay, from Javanese" and "Harmony; things in tune with each other."

## Where the pictures come from

- All screens are the real app (Laras Dev) on the `nx_foldcover` emulator at 1080×2400, with **invented data**: `tools/make.py`
  writes it, `tools/ui.py` drives the app and takes the pictures into `tools/shots/`, `tools/emulator.sh` sets the emulator up.
- The owner in the data lives near Kuala Lumpur (owner's choice, 2026-12-28): home Kuala Lumpur, world city Mecca, Kelang
  (Pelabuhan Klang) on the watch. The time and tide pages are from build 0.2.0, taken at that setting, Sun 27 Dec 2026, 19:20.
  The other pages are from the build before and were taken with London as home; none of them shows a place.
- The watch pictures are Casio's product pictures, as the app fetched them from casio.com.
- "waiting for the watch to come in range" is on some pages: the emulator has no watch.

## Measured, looked at, not checked

- `check`: no errors. Kept on purpose: the grid stands still for about 2.3 s to be read (`data-hold`); `tide-a.webp` is used
  twice (the page and the part of it that is swiped).
- Looked at: a frame from every state of every scene, the frames around all ten cuts, the frames at phone width.
- Words leaving the menu were lined up with the menu's own words on zoomed frames.
- Sound: music levelled to −17 LUFS, effects placed by their first strong sound. **Measured, not heard.** The file rendered on
  2026-12-28 is H.264 with AAC stereo, −16.9 LUFS, true peak −1.5 dB, no clipping.

## Weakest parts

- `grid`: plain, and six boxes with a line each is much to read in 2.3 s.
- The opening's three lines are 26 words in about 4 s: enough to take in, not to read each word.
