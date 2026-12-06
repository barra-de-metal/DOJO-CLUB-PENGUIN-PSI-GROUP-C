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


Headless training and the reinforcement-learning AI
---------------------------------------------------
compile: javac -cp jade.jar *.java   (HeadlessTrainer itself does not need jade.jar at runtime)

HeadlessTrainer plays matches without JADE (about 10,000 matches per second) following a
schedule file, then evaluates the learner against the heuristic AIs:
    java -cp . HeadlessTrainer training-schedule.properties
Each stage lists the pairs that play ("rl/aggressive,rl/defensive,rl/self"), how many matches,
the pool mode (current, random, predefined, mixed) and optional ranges for the points needed
to win (points=2-6) and for the size of random pools (poolSize=24-48). Players: rl (the
learner), self (frozen copy of the learner), random, aggressive, defensive, adaptive:<0-4>.
Keep every kind of opponent in every stage, otherwise the policy forgets the ones it stops
seeing. The trained policy is saved to learning\rl-policy.properties (-Ddojo.learning.dir).

ReinforcementPlayerAgent loads that file (or learning\rl-<agent name>.properties if it exists).
It explores and keeps learning during "train" series, and plays its best card otherwise
(-Ddojo.rl.learn=always|never changes that). Add it to the agents list, e.g.
"p10:ReinforcementPlayerAgent".

Protocol: "Hand#" messages now end with ownScore, oppScore, pointsToWin, round, maxRounds and
cards left in the pool (see GameContext); "NewMatch" ends with "#train" or "#play" followed by the comma-separated cards of the pool used
in that match. "Results" (already sent) is parsed by PlayerAgent and handed to onRoundResult.
Older agents ignore the extra fields. The "train" wizard also asks for the points to win and
the random pool size (single value or range). Training CSV files have two new columns,
pool_size and points_to_win. Random pools are regenerated until they contain a winning
combination, so no training matches are wasted on pools nobody can win.
The heuristic AIs live in Strategies.java and are shared by the JADE agents and the trainer;
DefensivePlayerAgent now assumes card values 1-9 (it used 10).

Card counting: CardTracker remembers the pool of the match and every card played (both cards of
each round are announced), so ReinforcementPlayerAgent knows which cards the opponent can still
hold. RLPolicy uses it to compute the real chance of winning each round and how much the opponent
would gain if it wins, whatever pool is being used. If the pool is not sent (older MainAgent) it
falls back to a generic deck. Policy files from before this change are rejected (format version 2);
retrain with HeadlessTrainer.
