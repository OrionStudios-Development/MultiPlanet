# MultiPlanet

MultiPlanet is an advanced Minecraft translation plugin developed by **OrionStudios Development**. It allows players from different countries to communicate seamlessly by automatically translating messages and server content into each player's preferred language.

Whether you run a small Minecraft server or a large network, MultiPlanet helps create a welcoming and accessible environment for everyone.

---

## Features

### Chat & Communication
- Real-time automatic chat translation.
- Private message translation.
- System message and plugin output translation.
- Automatic player language detection based on their Minecraft client.
- Individual language preferences for every player.

### Advanced Translation
- Inventory and GUI translation, including item names, descriptions and lore.
- Hologram translation.
- TAB list and scoreboard translation.
- Action bar and other server messages.
- Compatibility with popular chat managers.

### 🛠️ Smart Translation System
- Multiple translation providers.
- Asynchronous translation processing.
- Intelligent translation caching to reduce repeated requests and API usage.
- Custom translation provider support.
- Configurable bypass words to prevent specific terms from being translated.

### Formatting Preservation
MultiPlanet is designed to preserve the original appearance and functionality of translated content:

- Legacy Minecraft color codes.
- RGB / HEX colors.
- Bold, italic and other text formatting.
- Special characters and Unicode fonts.
- PlaceholderAPI placeholders.
- Plugin names, URLs and interactive components.

---

## Compatibility

| Component | Supported |
|---|---|
| Minecraft Java Edition | 1.20.x – 1.21.x |
| Bukkit | ✅ |
| Spigot | ✅ |
| Paper | ✅ |
| Purpur | ✅ |
| Velocity | ✅ |

Compatibility may vary depending on the MultiPlanet release.

---

## Dependencies

The following integrations are used by MultiPlanet:

- **PlaceholderAPI** – Placeholder support and compatibility.
- **PacketEvents** – Packet handling, depending on the plugin release.
- **DecentHolograms** – Hologram integration.
- **FancyHolograms** – Hologram integration.

Some integrations are optional and only required when using their respective features.

---

## Installation

1. Download the latest MultiPlanet release.
2. Place `MultiPlanet.jar` inside your server's `plugins` folder.
3. Install the required dependencies.
4. Restart your server.
5. Open `plugins/MultiPlanet/config.yml`.
6. Configure your translation provider and database.
7. Run `/lang` in-game to select your preferred language.

For advanced configuration, refer to the official documentation.

---

## Database Support

MultiPlanet supports multiple database solutions for storing player language preferences.

| Database | Description |
|---|---|
| H2 | Local database |
| SQLite | Local file-based database |
| MySQL | Remote or online database |
| MariaDB | Remote or online database |

**Redis** is used as database for translation cache.

---

## Translation Providers

MultiPlanet supports several translation providers:

- Google Translate
- Google Translate Free
- MyMemory

Provider availability and API requirements depend on the selected service.

---

### Permissions

| Permission | Description |
|---|---|
| `multiplanet.admin` | Access to administrative features |

---

## Configuration

MultiPlanet provides extensive configuration options, including:

- Translation provider selection.
- API keys and custom provider URLs.
- Chat translation modes.
- GUI, hologram, TAB and scoreboard translation.
- Database connection settings.
- Redis cache settings.
- Bypass words.
- Debug logging.
- Velocity network mode.

For the complete configuration reference, visit the official Wiki.

---

## Bug Reports & Support

Found a bug or have an idea for a new feature?

We encourage users to report issues and share suggestions through our official Discord community.

Please include your Minecraft version, server software, MultiPlanet version and relevant console logs when reporting a problem.

## License

MultiPlanet is open-source software developed by **OrionStudios Development** and licensed under the **MIT License**.

You are free to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the software, subject to the conditions of the MIT License.

---

## 🔗 Official Links

- 📚 **Documentation:** https://wiki.orionstudios.it
- 💬 **Discord Community:** https://discord.orionstudios.it

---

<p align="center">
  Made with ❤️ by OrionStudios Development
</p>
