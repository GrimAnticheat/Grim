# Training a CombatML model

This project turns labelled `/grim ml` recordings into a model file for the `CombatML` check. No model is included, and `CombatML` stays inactive until you add one.

## Collect data

1. Set `ml.recorder.enabled: true` in Grim's `config.yml` and run `/grim reload`.
2. Record known fights with `/grim ml record <player> <legit|cheat> [cheat-type]`, and stop them with `/grim ml stop`.
3. Review automatic recordings and label them with `/grim ml label <id> <legit|cheat> [cheat-type]`. Unreviewed recordings are never used for training.
4. Copy the `plugins/GrimAC/ml/recordings` folder to `training/data`.

Label a recording only when you are sure. Being flagged by another check is not proof, and a model trained on wrong labels repeats those mistakes.

Training needs full 10 second windows from at least 20 legit and 8 cheating players. These are minimums for the tools to run, not enough for a dependable model. Include skilled players, high ping players and every client version you support, or the model may flag them.

## Train

Python 3.12 or newer is required.

```
cd training
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python -m grimml.train data
```

On Linux and macOS, activate with `source .venv/bin/activate`.

This writes `output/model.grimml` and `output/report.json`.

## Read the report

Players and sessions used for training are never used for the results under `held_out`. With at least three cheat types, one is also kept out of training completely, to show how the model handles a cheat it has never seen.

- `false_alerts_per_hour` is the number of alerts per hour of legit combat. This matters most.
- `legit_players_alerted` is how many legit players would have alerted at least once.
- `recall` is the share of cheating windows that were found.
- `groups` repeats the results by ping, client version, cheat type and the most accurate legit players.

Do not use a model that alerts on legit players, or whose held-out set has only a few of them.

## Install

Copy `model.grimml` to `plugins/GrimAC/ml/model.grimml`, run `/grim reload` and check `/grim ml status`. `CombatML` also needs `experimental-checks: true`. It only alerts.

A model with another feature schema or a wrong checksum is refused, and all other checks keep running.

## Tests

```
python -m pytest
python -m tests.fixtures
```

The second command rewrites the fixtures that the Java tests use to compare both implementations. Run it after changing a feature, and raise the schema version in `schema.py` and `CombatSchema.java`. The model in those fixtures is trained on generated data and must not be used on a server.
