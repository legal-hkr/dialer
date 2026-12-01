# <img src="metadata/en-US/icon.png" width="42"/> Dialer

A private phone app for Android with its own call screen: T9 on the keypad, favorites and contacts for calling, Recents with Undo, two calls and conferences, RTT, two SIMs, blocking rules and blocked numbers, voicemail, backup, and no Internet access.

**Current version**: v0.2.1

Source code and releases: [git.hnet.sh/hkr/dialer](https://git.hnet.sh/hkr/dialer)

Bug reports and feature requests: [github.com/legal-hkr/dialer](https://github.com/legal-hkr/dialer/issues)

## Overview

Dialer becomes the default phone app and works with what the phone already has: the contacts in its own storage, its call history, its blocked numbers and its voicemail. Ringing is left to the system, so each contact’s ringtone and Do Not Disturb keep working. It never connects to the Internet: the place or country of an unknown number comes from data on the phone. No account of its own, no ads, no analytics.

## Screenshots

<img src="metadata/en-US/images/phoneScreenshots/1.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/2.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/3.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/4.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/5.png" width="200"/> <img src="metadata/en-US/images/phoneScreenshots/6.png" width="200"/>

## Features

### Keypad

- **T9**: Contacts and numbers from the call history as you type, with Polish letters matched on their basic keys (Ą on 2, Ł on 5), ordered by how often you call them
- **Numbers**: Formatted as you type, with the place of a landline or the country of a foreign number
- **Editing**: A cursor, pause and wait; paste picks the number out of copied text (such as an address or a message); touch and hold 1 for voicemail
- **Codes**: `*#06#`, PIN codes, USSD and secret codes (`*#*#…#*#*`), passed to the system

### Favorites, contacts and search

- **Favorites**: A grid of your favorite contacts, with Frequently called under them
- **Contacts**: The list for calling, with photos or colored avatars, the same as in the Contacts app
- **Search**: Names and numbers, including numbers from the call history
- **Contact page**: Every number, the latest calls, the SIM remembered for the contact, blocking; editing opens your contacts app

### Recents

- **History**: Calls grouped by day, with consecutive calls from the same number combined into one row
- **Filters**: Missed, received, outgoing, blocked and voicemail
- **Details**: Every call with a number, with the reason a call was missed or blocked, the rule that blocked or silenced it, and its features (Wi-Fi, HD, VoLTE, RTT)
- **Undo**: Deleting takes effect at once and can be undone; select several rows to copy, block or delete them
- **Missed calls**: One notification per caller with Call back, and Message when an SMS app is installed

### Call screen

- **Controls**: Mute, keypad, audio route, hold and add call; the screen turns off at the ear
- **Incoming calls**: A slider over the lock screen, decline with a message, call waiting
- **Several calls**: Swap and merge, conferences with their participants, and separating or hanging up one participant where the network allows
- **RTT**: Real-time text during a call where the carrier offers it: requested by either side, typed as a conversation, with Back to voice
- **After a restart**: Calls ring on Dialer’s own screen even before the phone is unlocked for the first time

### Two SIMs

- **Choice**: A split call button on the keypad and a sheet when the phone has no default SIM
- **Memory**: The SIM chosen for a contact is remembered and can be changed on the contact page
- **Which SIM**: Each call’s SIM in Recents and its details, on the incoming and call screens and in the incoming call’s notification; calls from one number on different SIMs stay in separate rows

### Blocking and voicemail

- **Blocking rules**: Calls from private numbers, numbers not in your contacts, and prefixes or countries you choose can be allowed, silenced or blocked; the rules pause after an emergency call, as the system’s list does
- **Blocked numbers**: The system’s list: add and remove numbers with Undo, or block them from Recents, the call details and the contact page
- **Voicemail**: The network’s new voicemail notification with Call voicemail; messages from a visual voicemail app in Recents, with a player

### Settings

- **Calls**: Calling accounts, the SIM remembered for each contact, the carrier’s settings, quick responses
- **Appearance**: Sort order, name format and avatar colors, as in the Contacts app
- **Backup**: The settings, blocking rules and blocked numbers, saved to a file you choose and restored from it, also on the first run
- **Language**: English or Polish, independent of the system language

## Permissions

The app has to be the default phone app; the system grants most of these with that role.

- **Phone**: Placing calls, the phone’s state and the calling accounts with their numbers
- **Call log** (read and write): Recents, and deleting from it
- **Contacts** (read): Names and photos for numbers; nothing is written
- **Voicemail** (read and write): Messages in Recents, marked heard and deleted
- **Notifications** and **full-screen calls**: Missed calls, voicemail, and incoming calls over the lock screen
- **Foreground service** and **wake lock**: The ongoing call’s notification and the screen turning off at the ear
- No Internet permission

## Requirements

- Android 14 (API level 34) or higher
- The phone’s built-in phone app left enabled: it handles emergency calls

## Building

```bash
git clone https://git.hnet.sh/hkr/dialer.git
cd dialer
./gradlew :app:assembleDebug
```

Set the Android SDK path in `local.properties` (`sdk.dir=…`) first. Unit tests run with `./gradlew test`.

The repository also holds `:diag` (Dialer diagnostics, `sh.hnet.dialer.diag`), a separate tool that reads what the phone and its carrier offer for calls. The diagnostics app is not released.

## Contributing

Development happens on [git.hnet.sh](https://git.hnet.sh/hkr/dialer). The [GitHub repository](https://github.com/legal-hkr/dialer) is a read-only mirror, updated on every push, and the place to report problems:

- **Issues**: Open them on [GitHub](https://github.com/legal-hkr/dialer/issues), with the app version and your Android version
- **Pull requests**: Welcome on GitHub as well, but they can’t be merged there – accepted changes are applied on git.hnet.sh and reach the mirror from there, so the pull request itself ends up closed rather than merged

## Tech stack

- **Language**: Kotlin
- **Min SDK**: Android 14 (API 34), **target SDK**: API 37
- **UI**: Jetpack Compose with Material 3 Expressive
- **Calls**: Telecom’s `InCallService` for the call screen
- **Data**: The system’s call log, contacts, blocked numbers and voicemail storage; DataStore for settings
- **Phone numbers**: [libphonenumber](https://github.com/google/libphonenumber) with its offline geocoder

## License

[GPL-3.0](https://www.gnu.org/licenses/gpl-3.0.en.html)

## Acknowledgments

- [Claude](https://claude.ai) by Anthropic – AI assistant that provided valuable support during the development process, helping with code implementation, architecture decisions, and documentation
