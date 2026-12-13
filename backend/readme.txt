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
Each stage lists the pairs that play ("rl/aggressive,ac/defensive,ac/acself"), how many matches,
the pool mode (current, random, predefined, mixed) and optional ranges for the points needed
to win (points=2-6) and for the size of random pools (poolSize=24-48). Players: rl, ac and tree
are trainable learners; self, acself and treeself are frozen exploratory copies; random, aggressive,
defensive and adaptive:<0-4> are heuristic opponents. Keep every kind of opponent in every stage,
otherwise a policy forgets the ones it stops seeing. The trained policies are saved to
learning\rl-policy.properties, learning\actor-critic-policy.properties and
learning\tree-policy.properties (-Ddojo.learning.dir).
Pairs such as rl/ac, rl/tree and ac/tree train both learners in the same match; player sides
alternate, and the stage match total is distributed approximately evenly across its pairs.
After each stage, evaluation also runs one head-to-head series for every unique pair in
eval.learners (rl/ac, rl/tree and ac/tree by default), using frozen copies so these games do not
change the trained policies. eval.matches applies to each pair and pool.

The ActorCriticPolicy is a dependency-free Java MLP: a 36-48-1 actor scores each card, and an
18-48-1 critic estimates the state value. Both receive a compact exponential-moving-average
memory of previous states. It learns on-policy with a softmax actor, a value baseline, discounted
match returns, Adam updates, and periodic batch flushes. HeadlessTrainer resumes automatically
from actorcritic.out (default: learning\actor-critic-policy.properties) when that file exists, then
atomically saves the updated model after each stage. Set actorcritic.in to load a different starting
checkpoint; actorcritic.out, actorcritic.lr, actorcritic.batch and actorcritic.entropy are also
configurable in the schedule.
Headless training supports "ac" for the learner and "acself" for frozen self-play. To run it in
JADE, add "p10:ActorCriticPlayerAgent"; it loads the shared policy (or
learning\actor-critic-<agent name>.properties), learns during "train", and saves when training
finishes. Use -Ddojo.actorcritic.learn=always|never to override that behavior.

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

Meta-training (all vs all)
--------------------------
Lets several AIs train each other: every selected AI plays every other one (round robin).
1. Start MainAgent and at least two PlayerAgents as usual.
2. Enter "meta" in the MainAgent terminal and answer the wizard:
   - AIs: numbers or names separated by commas ("1,2,3" or "p1,p2,p3"), or "all". At least two.
   - Matches for EACH pair: with 3 AIs and 10000 matches, 1 vs 2, 1 vs 3 and 2 vs 3 play 10000
     matches each (30000 in total). N AIs make N*(N-1)/2 pairs.
   - Cycles: the matches of every pair are split into this many blocks, and each cycle plays all
     the pairs once before the next cycle starts (blank = 10, or fewer if there are fewer matches).
     1 = each pair plays all its matches in one block (1 vs 2 x10000, then 1 vs 3 x10000, ...).
     With several cycles a learning AI keeps meeting every opponent, so it does not forget one
     while it trains against another (same reason as keeping every opponent in each stage of
     training-schedule.properties). The total number of matches per pair does not change.
   - Pool mode, seed, points to win and random pool size: the same questions as "train".
3. Every block is a normal training series: the learning AIs (ReinforcementPlayerAgent,
   AdaptivePlayerAgent) keep learning and save their state at the end of each block. Sides
   alternate every match.
4. A single CSV for the whole meta-training is written to backend\training-results\ (match numbers
   continue from 1 to the total; the seed column holds the seed of that block: <seed> + block
   index, starting at 0, in schedule order). Progress is printed every 10% and after each block;
   at the end the terminal shows a ranking and a head-to-head table.
The schedule and the tables live in MetaTrainingPlan.java (no JADE needed); the wizard and the
behaviour that plays the blocks are in MainAgent.java ("meta" command, MetaTrainingManager).
Meta-training goes through JADE like "train" (ACL messages), so it is much slower than HeadlessTrainer.
