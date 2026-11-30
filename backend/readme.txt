compile: javac -cp jade.jar *.java

Game settings are loaded from game.properties in the current working directory.
The file defines pool.cards (comma-separated ELEMENT-VALUE-COLOR cards),
match.pointsToWin, and match.maxRounds. Run the program from this directory.
To load a different file, set the JVM property -Ddojo.config=<path>.

execute example: java -cp ".;jade.jar" jade.Boot -gui -agents "main:MainAgent;p1:PlayerAgent;p2:AgressivePlayerAgent;p3:DefensivePlayerAgent;p4:AdaptivePlayerAgent;p5:PlayerAgent;p6:AgressivePlayerAgent;p7:DefensivePlayerAgent;p9:AdaptivePlayerAgent;"
