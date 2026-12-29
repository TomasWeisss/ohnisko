#!/bin/sh
# Adds the spam marked on the connected phone to the list that comes with the app. Needs a debug build on the phone.
set -eu
cd "$(dirname "$0")/.."
adb=$(command -v adb || echo "${ANDROID_HOME:-$HOME/Library/Android/sdk}/platform-tools/adb")
# The copied mails are private, so they are deleted again whatever happens.
SPAM_DATA=$(mktemp -d)
export SPAM_DATA
trap 'rm -rf "$SPAM_DATA"' EXIT
for file in files/marked.json files/lessons.json shared_prefs/settings.xml; do
    "$adb" exec-out run-as tomasweiss.ohnisko cat "$file" > "$SPAM_DATA/$(basename "$file")"
done
./gradlew testDebugUnitTest --tests '*UpdateSpamList' --rerun --quiet
git diff --stat -- app/src/main/resources/spam.txt
echo "Check app/src/main/resources/spam.txt before committing it."
