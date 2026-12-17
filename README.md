# MineStoreRecode
A recode of the MineStore plugin for Minecraft servers.
Download the plugin from my [JENKINS](https://js.chrommob.fun) server here: [MineStoreRecode](https://js.chrommob.fun/job/MineStore/)
# Table of Contents
1. [Configuration](#Configuration)
2. [Auto-Updates](#Auto-Updates)
3. [Permissions](#Permissions)
4. [Placeholders](#Placeholders)
5. [Addons](#Addons)
## Configuration
### config.yml
```yaml
# MineStore Configuration
# This is the configuration file for MineStore.
# Only enable debug if requested by a MineStore developer. 
debug: false
# This is the language that is used by the plugin. This config option is required. Available languages: en_US, cs_CZ, ru_RU, ua_UA but you can create your own language file.
language: en_US
# Store URL is the URL to your MineStore website. This config option is required.
store-url: "https://store.example.com"
weblistener:
  secret-enabled: false
  # This is the secret key that is used to authenticate the webhooks. This config option is required if secret-enabled is set to true.
  secret-key: extraSecretKey
api:
  key-enabled: false
  # This is the secret key that is used to authenticate the API. This config option is required if key-enabled is set to true.
  key: apiSecretKey
# From this point on, all config options are optional.
auth:
  # This is the amount of time in seconds that the player has to authenticate their Minecraft account with MineStore website.
  timeout: 300
store-command:
  # If this config option is set to true, the player will be sent a link to the MineStore website when they run the /minestore store command.
  enabled: false
mysql:
  # If this config option is set to true, the plugin will use MySQL database to store data.
  enabled: true
  # Choose which player data fields are synchronized. Existing database values are left unchanged when disabled.
  sync-balance: true
  sync-prefix: true
  sync-suffix: true
  sync-player-group: true
  # This is the host of the MySQL database. This config option is required if MySQL is enabled.
  ip: localhost
  # This is the port of the MySQL database. This config option is required if MySQL is enabled.
  port: 3306
  # This is the username of the MySQL database. This config option is required if MySQL is enabled.
  username: root
  # This is the password of the MySQL database. This config option is required if MySQL is enabled.
  password: superSecretPassword
  # This is the name of the MySQL database. This config option is required if MySQL is enabled.
  database: minestore
buy-gui:
  # If this config option is set to true, the player will be able to buy packages from the GUI.
  enabled: true
  # All of the following config options are optional and are used to customize the GUI.
  back:
    # Item that is used to go back to the previous menu.
    item: BARRIER
    # Name of the item that is used to go back to the previous menu.
    name: <red>Back
    # Lore of the item that is used to go back to the previous menu.
    description: <red>Go back to the previous menu!
  category:
    # Title of the GUI that is used to display categories.
    title: <bold><blue><obfuscated>TESTTESTTESTTESTTEST
    # Name of the item that is used to go to the category menu.
    name: <gold>%category%
  subcategory:
    # Title of the GUI that is used to display subcategories.
    title: <red><bold>%category%
    # Name of the item that is used to open the subcategory menu.
    name: <gold>%subcategory%
  package:
    # Title of the GUI that is used to display packages.
    title: <red><bold>%subcategory%
    # Name of the item that is used to open the package menu.
    name: <gold>%package%
    # Lore of the item that is used to open the package menu.
    description: <white>%description%
    # Format of the price of the package.
    price: '<green>Price: </green><gold>%price%USD</gold>'
  subscription:
    # Message that is sent to the player when they run the /minestore subscriptions command.
    title: <red><bold>Subscriptions:</red>
    # Format the message returned by the API.
    status: <dark_green>%message%</dark_green>
    # Format of the URL of the subscription management.
    url: <click:open_url:%url%><yellow>%url%</yellow></click>
# Controls over-the-air updates of MineStore's inner plugin jars (no outer jar replacement needed).
# All manifests are signed with ECDSA P-256, every jar is verified by SHA-256 and byte size, and failed boots roll back automatically.
auto-update:
  # Controls when MineStore downloads signed inner-jar updates (changes take effect on restart):
  #   ask      - Check for signed updates on startup and notify admins (minestore.admin) to run /ms update (default).
  #              Note: on a fresh install with no cached jars, the initial release is still downloaded on first boot.
  #   auto     - Automatically download, verify, and stage signed updates on startup before enabling.
  #   disabled - Never check for or download updates; keep running currently cached jars.
  mode: ask
  # Release channel to track for signed inner-jar updates:
  #   stable - Production releases built from master.
  #   dev    - Pre-release builds from dev (falls back to stable if stable has a newer build or dev is unavailable).
  channel: stable
```
## Auto-Updates
MineStore ships a thin loader jar (`MineStore-Loader-<loaderVersion>.jar`) and downloads its signed inner platform and common modules from `https://chrommob.github.io/MineStoreRecode` into `plugins/MineStore/dependencies/releases/` (or the equivalent mod/proxy data directory). Inner plugin versions use `<pluginVersion>-b<build>` on `stable` (e.g. `3.9.2-b15`) and `<pluginVersion>-dev-<build>` on `dev` (e.g. `3.9.2-dev-15`).

### Modes & Channels
- **`auto-update.mode`**:
  - `ask` *(default)*: Checks the configured channel on startup and notifies the console and joining players with `minestore.admin` when a newer compatible release is available. Run `/ms update` to download and stage it for the next restart.
  - `auto`: Automatically downloads, verifies, and stages newer compatible releases on startup before enabling.
  - `disabled`: Skips all update checks and boots from cached jars.
  - On a brand-new install with no cached or bundled inner jars (and `mode` not `disabled`), MineStore automatically fetches the initial signed release so the plugin works out of the box.
- **`auto-update.channel`**: `stable` (built from `master`) or `dev` (pre-releases built from `dev`; automatically falls back to `stable` if `stable` has a newer build or `dev` is unavailable).

### Admin Commands
- `/ms update` (`minestore.admin`) — Downloads, verifies, relocates, and stages the latest signed release on the configured channel for the next server restart.
- `/ms update check` (`minestore.admin`) — Checks the configured channel for an update on demand.
- `/ms update rollback` (`minestore.admin`) — Switches the next boot target back to the last known good release.
- `/ms version` (`minestore.version`) — Displays website version, plugin version/channel, loader version, and any pending/staged update.

### Safety & Local Development
- **Cryptographic verification**: Manifests are verified with pinned ECDSA P-256 public keys (`SHA256withECDSA`), anti-downgrade per-channel serial numbers, `bootstrapper.min_api` compatibility checks, HTTPS host allowlisting, and per-file SHA-256 + byte-size verification.
- **Atomic staging & rollback**: Updates are staged in `.staging` before switching `current.txt`. If a new release fails to load or enable, it is recorded in `blocked.txt` and MineStore automatically rolls back to `last-good.txt`.
- **Local bundled builds**: To build a self-contained jar with `/jars/*.jarjar` bundled inside (e.g. for offline testing), run `./gradlew finalJar -PbundleJars=true`.
## Language
### en_US.yml
```yaml
auth:
  # Message that is sent to the player when they try to authenticate their Minecraft account with MineStore website.
  initial-message: <dark_green>You are trying to login in to our store. <click:run_command:/ms
    auth><bold><gold>CLICK HERE</gold></bold></click> to confirm authorization! If
    you are not able to click run /minestore auth.
  # Message that is sent to the player when they successfully authenticate their Minecraft account with MineStore website.
  success-message: <dark_green>You have successfully logged in to our store!</dark_green>
  # Message that is sent to the player when they try to authenticate their Minecraft account with MineStore website but they do not have a pending auth.
  failure-message: <dark_red>You do not have pending auth!</dark_red>
  # Message that is sent to the player when they fail to authenticate their Minecraft account with MineStore website due to timeout.
  timeout-message: <dark_red>You have failed to log in to our store!</dark_red>
store-command:
  # Message that is sent to the player when they run the /minestore store command.
  message: <dark_green>Visit our store <click:open_url:%store_url%><hover:show_text:'<gold>Click
    to open the store!'><bold><gold>here</gold></bold></hover></click>!</dark_green>
buy-gui:
  # Message that is sent to the player when they click on package item.
  message: <dark_green>To buy <red><bold>%package%</bold></red> click <click:open_url:%buy_url%><bold><gold>HERE</gold></bold></click>!
```
## Permissions
- **minestore.admin**
  - Allows the player to receive join notifications for pending updates and configuration errors, and to run `/ms update`, `/ms update check`, and `/ms update rollback`.
- **minestore.version**
  - Allows the player to use `/ms version` to inspect the website, bootstrapper, and active OTA release versions.
- **minestore.auth**
  - Allows the player to use the `/minestore auth` command. This command allows the player to authenticate their Minecraft account with MineStore website.
- **minestore.buy**
  - Allows the player to use the `/buy` command. This command allows the player to display GUI.
- **minestore.reload**
  - Allows the player to use the `/minestore reload` command. This command reloads the config.yml file.
- **minestore.setup**
  - Allows the player to use the `/minestore setup` command. This command allows the player to edit the config.yml file in-game.
- **minestore.store**
  - Allows the player to use the `/store` command. This command sends the player link to the MineStore website.
- **minestore.subscriptions**
  - Allows the player to use the `/minestore subscriptions` command. This command allows the player to display subscriptions.
- **minestore.addons**
  - Allows the player to use the `/minestore addons` command. This command allows the player to see all loaded addons.
## Placeholders
- Profile
  - **%ms_player_spent%**
    - Example: %ms_player_spent% will return the amount of money the player has spent.
- TopDonators
  - **%ms_top_donator_username_number%**
    - Example: %ms_top_donator_username_1% will return the username with the most amount of money donated.
    - Example result: `Notch`
  - **%ms_top_donator_price_number%**
    - Example: %ms_top_donator_price_1% will return the amount of money donated by the user with the most amount of money donated.
    - Example result: `1000000`
- LastDonators
  - **%ms_last_donator_username_number%**
    - Example: %ms_last_donator_username_1% will return the username of the last person to donate.
    - Example result: `Steve`
  - **%ms_last_donator_price_number%**
    - Example: %ms_last_donator_price_1% will return the amount of money donated by the last person to donate.
    - Example result: `100`
  - **%ms_last_donator_package_number%**
    - Example: %ms_last_donator_package_1% will return the name of the package the last person to donate bought.
    - Example result: `VIP`
- DonationGoal
  - **%ms_donation_goal_current%**
    - Example: %ms_donation_goal_current% will return the current amount of money donated.
    - Example result: `400`
  - **%ms_donation_goal_target%**
    - Example: %ms_donation_goal_target% will return the target amount of money to be donated.
    - Example result: `1000`
  - **%ms_donation_goal_percentage%**
    - Example: %ms_donation_goal_percentage% will return the percentage of the donation goal that has been reached.
    - Example result: `40`
  - **%ms_donation_goal_bar_number%**
    - Example: %ms_donation_goal_bar_10% will return a bar that represents the percentage of the donation goal that has been reached.
    - Example result if percentage is 50%: ![image](https://user-images.githubusercontent.com/62996347/225689985-d6ee5fbc-a80b-484b-908e-046c2869f784.png)

## Addons
### Where to put addons
Addons should be placed in the `plugins/MineStore/addons` folder.
