# Ohnisko

An unofficial, community-made email app for Centrum.cz, with a spam filter of its own and other features that make mail nicer to use.

Everything stays on your phone unless the app says otherwise.

Not made by, connected to or approved by Centrum or Economia.

- In Czech, Slovak and English. It follows the languages of the phone, and it can have its own in *Settings > Apps > Ohnisko > Language*. The names of folders come from Centrum.
- Signing in to a new account starts a short setup. It offers to check the whole inbox for spam in the background, asks about logos, pictures and conversations, and ends at the suspected spam.
- New mail is checked about every 15 minutes, which is the most Android allows. It is filtered first, so neither spam nor suspected spam notifies. Bulk mail that Centrum sorts out has its own silent notifications.
- The filter knows common tricks such as disguised letters or posing as a well-known company, and learns from what you mark, the inbox and the people you wrote to. Nothing leaves the phone except requests to Centrum and the question for a new version, unless you turn on pictures or logos.
- Anyone can write any sender into a mail, so for people you wrote to and senders you trust or allow pictures, the app reads what Centrum's server found out about it. If the sender looks forged, the mail shows a warning, loads no pictures and is filtered like any other. If nothing confirms the sender, which also happens to small companies with a poor setup, there is no warning, but the mail is filtered like any other and allowed pictures wait for a tap. If Centrum says nothing at all, the sender stays trusted unless the mail uses a spam trick.
- It comes with a list of common spam domains and subjects, `app/src/main/resources/spam.txt`, so it works before learning anything.
- *Share what it learned* saves the spam domains and subjects it learned from your marked spam as a text file, in the format of `spam.txt`, and opens the share menu. It leaves out whole mails and subjects with your name. The app can't import such a file yet.
- At first it only marks what looks like spam in the list, with a bar above the inbox to review it. *Move spam automatically* makes it use Centrum's own "Mark as spam".
- Normal checks cover the newest 300 mails. *Check older mail* looks through the whole inbox once and only lists what it finds.
- Pictures that came with a mail always show. Those from the internet load only from senders you allow, because they tell the sender that you opened the mail. *Always show pictures* loads them everywhere except in suspected spam. Mail in every folder but the sent mail and drafts is judged before anything of it loads from the internet.
- *Show sender logos* is off at first. It gets website icons from DuckDuckGo, which then sees the domains that write to you, but no addresses or mail.
- *Conversations* is experimental and off at first. It shows a mail together with its answers, also the sent ones, and hides the copies of earlier mails behind •••. Centrum doesn't tell what belongs together, so it goes by the subject and the people. Your answers then also name the mail they answer, so other mail programs can group them.
- A forwarded mail shows who wrote it like a sender, instead of the lines that mail programs put above it. No standard says what they look like, so this knows the common ones in Czech, Slovak, English and German, and leaves others as they are. The list of mails shows how the forwarded mail starts, which has to be loaded because Centrum's preview ends before it. Not for suspected spam, because anyone can write such lines.
- Files are below the text of a mail, with a preview of pictures and PDFs. A tap opens them from the app's own cache, and the arrow copies them to Downloads. Pictures and PDFs open in the app itself, and are decoded in a separate process without any permissions, so a harmful file can't reach your mail or password. Web pages, archives, unknown files and those that aren't what their name says ask first, and apps can only be saved. Files in suspected spam stay closed. Previews load up to 10 MB each, or 2 MB on mobile data, and only from Centrum.
- Invitations show their date and place, and *Add to calendar* opens the calendar app with them filled in. They can't be accepted or declined yet.
- Deleting means moving to the trash. Only *Empty trash* deletes for good, and it asks first.
- The pencil next to the labels in the menu adds, renames, recolours, sorts and deletes them, for Centrum's website and app too. The label button of a mail can also make a new one. Deleting a label keeps its mail.
- Drafts are saved on this phone first, and go to Centrum when you close them or leave the app. Until then they are marked at the top of the drafts folder, and signing out deletes them. Centrum can't change a draft, so each time a new copy replaces the old one, which goes to the trash. A draft with more than 5 MB of files stays on this phone. If you change a draft in two places at once, both versions stay.
- When you open the app, it asks GitHub for a new version, at most once a day. GitHub sees nothing but the IP address of the phone. A new version shows above the inbox and in the settings, and a tap downloads it from GitHub and installs it. Android asks first, and only accepts it if it has the same signature.

It uses an undocumented API of Centrum, see `Api.kt`, so it can break at any time.

Not there yet: formatted text, contacts from the phone, several accounts, faster notifications.

## Install

Needs Android 13 or newer. Get the APK from the [newest release](https://github.com/TomasWeisss/ohnisko/releases/latest).

## Build

Needs the Android SDK and the Java runtime of Android Studio.

```
./gradlew testDebugUnitTest installRelease
```

Debug builds stutter, because Android compiles nothing in them ahead. A release build made here has the same signature as a debug build, so each can replace the other and keeps the data.

Every push to `main` builds a signed APK and publishes it as a GitHub release, see `.github/workflows/release.yml`. Work happens on `dev`. A build made here can't replace a published release that is already installed, or the other way round. With `-PidSuffix=.test` it is installed next to it.

Gradle only accepts libraries and plugins with a checksum in `gradle/verification-metadata.xml`. After changing the version of any, look at what is new, and then add its checksums. With an empty Gradle cache, or it misses files that are already here:

```
GRADLE_USER_HOME=$(mktemp -d) ./gradlew --write-verification-metadata sha256 testDebugUnitTest assembleRelease assembleDebug lintDebug
```

This only adds the file of `com.android.tools.build:aapt2` for the system it runs on, but the release needs the one for Linux.

Spammers change domains every few weeks, so before a release update the list from what you marked on a phone, with a debug build installed (`./gradlew installDebug`):

```
tools/update-spam-list.sh
```

It leaves out subjects with your name and never saves whole mails. Still look at the diff before committing.
