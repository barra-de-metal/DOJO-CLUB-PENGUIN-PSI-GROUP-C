compile: javac -cp jade.jar *.java

execute example: java -cp ".;jade.jar" jade.Boot -gui -agents "main:MainAgent;p1:PlayerAgent;p2:AgressivePlayerAgent;p3:DefensivePlayerAgent;p4:AdaptivePlayerAgent;p5:PlayerAgent;p6:AgressivePlayerAgent;p7:DefensivePlayerAgent;p9:AdaptivePlayerAgent;"
