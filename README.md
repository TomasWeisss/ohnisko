# Centrumum

A small Material You mail app for Centrum.cz, with a spam filter that runs on the phone. Not made by or connected to Centrum.

- New mail is checked about every 15 minutes, which is the most Android allows. It is filtered first, so spam doesn't notify.
- The filter knows common tricks such as disguised letters, and learns from what you mark, the inbox and the people you wrote to. Nothing leaves the phone except requests to Centrum.
- At first it only notes what it would do. *Move spam automatically* makes it use Centrum's own "Mark as spam".
- Deleting always means moving to the trash.

It uses the undocumented API of Centrum's own Android app, see `Api.kt`, so it can break at any time.

Not there yet: writing mail, opening attachments, inline pictures, several accounts, faster notifications.

## Build

Needs the Android SDK and the Java runtime of Android Studio.

```
./gradlew testDebugUnitTest installDebug
```
