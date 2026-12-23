# MedievalDungeon

Paper plugin for Java 21 that generates medieval structures in front of the player.

## Commands

- `/dungeon spawn` — create the original compact medieval house.
- `/dungeon tower` — create a fortified three-storey tower house.

Both commands use the `medievaldungeon.spawn` permission (OP by default).

## Tower house

The tower is a large structure with a stone plinth, three furnished levels, four attached corner turrets, slit windows, framed glass windows, crenellations, a stepped dark-oak roof, a lightning-rod finial, an arched entrance and hanging lanterns. It checks a 15×15×34 clearance volume before building and does not start if blocks obstruct the build area.

Build with Maven from the repository root:

```bash
mvn --batch-mode -pl MedievalDungeon -am clean package
```
