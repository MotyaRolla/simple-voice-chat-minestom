# Simple Voice Chat for Minestom (26.4)

An updated fork of [LooFifteen/simple-voice-chat-minestom](https://github.com/LooFifteen/simple-voice-chat-minestom) implementing the [Simple Voice Chat](https://github.com/henkelmax/simple-voice-chat) server protocol (compatibility version `18`) for **Minestom 26.4** on **Java 25**.

> [!NOTE]
> This library implements the core Simple Voice Chat protocol for Minestom. Proximity voice chat and sound categories are supported; additional features such as groups and full configuration options are still work in progress.

## Features

- [x] Proximity voice chat (UDP + AES encryption)
- [x] Sound categories
- [x] Minestom `26.4` (`2026.12.08a-26.4`) & Java `25` support
- [x] End-to-end protocol test suite (`VoiceChatE2ETest`)
- [ ] Groups
- [ ] Customisation
  - [ ] Codec
  - [x] Distance
  - [ ] MTU
  - [ ] Keepalive interval
  - [ ] Recording

## Requirements

- **Java:** 25+
- **Minestom:** `2026.12.08a-26.4` (Minecraft 26.4)
- **Client:** Simple Voice Chat mod (protocol version 18)

## Building & Installing Locally

```bash
./gradlew build publishToMavenLocal
```

Then add it to your Minestom project:

```kotlin
repositories {
    mavenCentral()
    mavenLocal()
}

dependencies {
    implementation("dev.lu15:simple-voice-chat-minestom:0.3.0-26.4-SNAPSHOT")
}
```

## Usage

```java
// Start the voice chat server (can share the same UDP port as the Minecraft TCP bind)
VoiceChat voiceChat = VoiceChat.builder("0.0.0.0", 25565).enable();
```

## Testing

Run the unit and end-to-end voice protocol tests (handshake, UDP authentication, connection check, and proximity Opus audio relay between two clients):

```bash
./gradlew test
```

## License

MIT License — originally created by [LooFifteen](https://github.com/LooFifteen).
