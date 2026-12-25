# Manual test checklist

Run this on a private test server, never on a public one. The automated tests use simulated packets, so this list covers what only a real client and server can show.

## Setup

1. Install the plugin and [ViaVersion](https://github.com/ViaVersion/ViaVersion) if you test clients that differ from the server version.
2. Set `experimental-checks: true` in `config.yml`.
3. On an existing installation, copy the `ModernCombat` group, `!AimAssist` and `!AutoShieldBreaker` from the bundled `punishments.yml`. Grim never changes that file for you, and it warns at startup about checks that cannot alert.
4. Run `/grim reload` and `/grim verbose`, and use two accounts without `grim.exempt`.
5. Note the client version, server version and ping for every unexpected flag, and record the check name with the text behind it.

## Server platforms

| Platform | What to do | Expected |
| --- | --- | --- |
| Paper, Spigot and Folia | Start, join, fight, run `/grim reload`, stop | No errors from Grim in the console |
| Fabric | Same | Same |
| Any | Upgrade from an older Grim `config.yml` | Old settings are kept and the new sections are added |

## Legit play

None of these may flag a check from this fork. Use 1.8, 1.20.4, 1.21.1 and the newest client unless a version is given.

| What to do | Client | Checks at risk |
| --- | --- | --- |
| Swap to a sword and attack in one motion, 50 times | All | PostActionSlot, PostMovementSlot |
| Attack and swap back as fast as you can, 50 times | All | PostActionSlot, IllegalFastSwapBack |
| Stand completely still while attacking, swapping and eating | 1.9 to 1.21.1 | IllegalFastSwapBack, PostMovementUse |
| Fight with 200 ms ping and with packet loss | All | All Post checks, IllegalFastSwapBack |
| Freeze the client for two seconds by dragging its window, then fight | All | All Post checks, AutoClicker |
| Get teleported while attacking and swapping | All | PostMovementAttack, AngleRetentionFailure |
| Hold right click while scrolling through the hotbar | All | PostActionSlot, PostMovementUse |
| Click as fast as possible, including butterfly and drag clicking, for five minutes | 1.8 | AutoClicker |
| Fight for ten minutes with low, medium and high mouse sensitivity, changing it once | All | AimAssist |
| Fight with cinematic camera, and with a controller if you have one | All | AimAssist |
| Flick between two opponents for five minutes | All | AngleRetentionFailure, TriggerBot |
| Hit as soon as the crosshair reaches a strafing opponent | All | TriggerBot |
| Break shields with an axe by hand, 50 times | 1.9 and newer | AutoShieldBreaker |
| Do stun slams by hand as fast as possible, 30 times | 1.21 and newer | StunSlam |
| Practise jump resets for ten minutes, and fight while holding jump | All | AutoJumpReset |

## Cheats

Only use clients you trust, on a separate account and machine. Fight for at least five minutes per module, because most checks need many samples.

| What to do | Expected |
| --- | --- |
| Trigger bot without a delay | TriggerBot |
| Auto clicker with a fixed delay | AutoClicker |
| Auto clicker with a random delay | Usually no flag, this is a known gap |
| Aim assist or smooth aim | AimAssist, except at very low mouse sensitivity |
| Kill aura that turns back after each hit | AngleRetentionFailure |
| Automatic shield breaker | AutoShieldBreaker |
| Automatic stun slam | StunSlam |
| Automatic jump reset | AutoJumpReset |
| Attack and swap back in the same tick | PostActionSlot on 1.8 and on 1.21.2 or newer, IllegalFastSwapBack in between |

No statistical check may cancel a hit, set a player back, kick or ban with the default settings.

## Recorder and model

| What to do | Expected |
| --- | --- |
| Run `/grim ml status` with default settings | It reports no model and that the recorder is off |
| Set `ml.recorder.enabled: true`, reload, and run `/grim ml record <player> legit` during a fight | A file appears in `plugins/GrimAC/ml/recordings` |
| Trigger a flag from a check listed under `suspicious-checks` | `/grim ml status` shows a new recording |
| Disconnect while being recorded | The recording is finished and can be labelled |
| Search the `ml` folder for the player's name, UUID and IP address | No result |
| Put a damaged `model.grimml` in the `ml` folder and reload | The console says it was refused, and other checks keep working |
