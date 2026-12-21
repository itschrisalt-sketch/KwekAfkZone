# AfkZone

## Build on GitHub
1. github.com > New repository (name: AfkZone) > Create.
2. "uploading an existing file" > upload AfkZone-source.zip (do NOT unzip) > Commit.
3. Add file > Create new file. Name it: .github/workflows/build.yml
   Paste the contents of build.yml > Commit.
4. Actions tab > wait for the green check > open the run > Artifacts > AfkZone.
5. Unzip the download, put the .jar in your server's plugins folder, restart.

Red X? Open the run, copy the error lines, send them to Claude.

## Set up in game
/afkzone wand          (left click one corner, right click the other)
/afkzone create spawn  (stand where /afkzone tp should put players)
Done. Default reward: $100 every 5 minutes, 15% chance of a diamond.

## Commands
Players: /afkzone tp [zone] | claim | stats | top   (short: /afkz)
Admin (afkzone.admin):
  /afkzone list
  /afkzone delete <zone>
  /afkzone setspawn <zone>
  /afkzone interval <zone> <seconds>
  /afkzone permission <zone> [node]     (VIP-only zone; empty = everyone)
  /afkzone rewards <zone>               (shows reward ids)
  /afkzone addcmd <zone> <chance> <command>
  /afkzone additem <zone> <chance>      (item in your hand, keeps Nexo/custom data)
  /afkzone delreward <zone> <id>
  /afkzone reload

Examples
  /afkzone addcmd spawn 5 cratekey give %player% littlecrocodile_key 1
  /afkzone addcmd spawn 100 eco give %player% 50

VIP: give afkzone.multiplier.2 (up to .5) for extra reward rolls.
Alt accounts: max-per-ip in config.yml. afkzone.bypass.iplimit skips it.
If your server is behind a proxy without IP forwarding, set max-per-ip: 0.
/afk teleport: set tp-on-afk-zone: "spawn" in config.yml.
EssentialsX auto-kick is blocked inside zones. Using CMI's AFK kick? Exempt players in CMI,
and set player-idle-timeout=0 in server.properties.
