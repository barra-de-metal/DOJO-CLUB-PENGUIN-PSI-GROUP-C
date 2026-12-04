compile: javac -cp jade.jar *.java

Game settings are loaded from game.properties in the current working directory.
The file defines pool.cards (comma-separated ELEMENT-VALUE-COLOR cards),
match.pointsToWin, and match.maxRounds. Run the program from this directory.
To load a different file, set the JVM property -Ddojo.config=<path>.

Training:
1. Start MainAgent and at least two PlayerAgents as usual.
2. Enter "train" in the MainAgent terminal, select the two AIs, match count,
   pool mode, and an optional random seed.
3. Each training series keeps the agents alive while changing the pool between
   matches. Random pools contain the same number of cards as game.properties,
   with elements and colors chosen randomly and values from 1 to 9.
4. Predefined mode cycles through backend\pools\*.properties (including the
   bundled balanced-12 and high-values-12 examples). Mixed mode selects among
   those profiles and newly generated random pools. Add profiles using the same
   format as game.properties; each can also define match limits.
5. Per-match results are written to backend\training-results\ as CSV files.
   The seed is included so the pool sequence and card shuffles can be repeated.

AdaptivePlayerAgent persists its weights and statistics in an append-only
backend\learning\adaptive-<agent-name>.journal by default. If that journal is
locked during sync, it writes a separate recovery snapshot instead of
overwriting the locked file. The latest weights and counters are also written
separately to adaptive-<agent-name>.current.properties, but only once when a
train series finishes. Locked current-state files get a recovery snapshot;
older snapshots are cleaned up after a successful update. Existing
adaptive-<agent-name>.properties files are loaded as legacy state. Change the
storage directory with -Ddojo.learning.dir=<path> and keep the same JADE local
agent name to resume.
Random training pools use values 1-9; values 10+ are not included because the
current rules do not yet give special cards distinct effects.

execute example: java -cp ".;jade.jar" jade.Boot -gui -agents "main:MainAgent;p1:PlayerAgent;p2:AgressivePlayerAgent;p3:DefensivePlayerAgent;p4:AdaptivePlayerAgent;p5:PlayerAgent;p6:AgressivePlayerAgent;p7:DefensivePlayerAgent;p9:AdaptivePlayerAgent;"
