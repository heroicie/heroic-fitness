# Heroic Fitness

An Android app built on the `android/example` module of this repository (forked from
[cihataykas/talktofit-3d-exercises](https://github.com/cihataykas/talktofit-3d-exercises), MIT).

It adds favourites, area and equipment filters, a 20-minute workout planner (one or two areas, or
mobility), your own exercise lists, saved workouts and history, "My kit" (what you have and what you
can do with it), and an Android TV host that a phone controls over the local network.

## Build

```
cd android
./gradlew :example:assembleDebug
adb install -r example/build/outputs/apk/debug/example-debug.apk
```

The app id stays `app.talktofit.exerciseplayer.example`, so updates install over the top and keep data.

## Exercise classification

`android/example/src/main/assets/tags.json` holds each exercise's main equipment, extra kit and,
where reviewed, its area. It is made by:

```
cd android/example
python3 tools/tags.py
```

`tools/tags.py` works the equipment out from each clip and its name, then applies
`tools/curated.json`, the hand-reviewed edits. To make edits from the app official, add them to
`curated.json` (one exercise per line) and run the script again. Kit and area names are the app's
(`WEIGHTS`, `MACHINE`, `LEGS`, ...) or ones listed under `kits` and `areas` in that file. On start,
the app drops any edit on the phone that now matches what it ships.
