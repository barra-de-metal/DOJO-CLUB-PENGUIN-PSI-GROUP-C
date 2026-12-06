// PlayerAgent.java
// Base AI player. By default it picks a random card ("random").
// To create another kind of AI, extend this class and override:
//   - getStrategy()  -> name used to select it from the menu
//   - chooseCard()   -> the actual decision logic
// It registers in the DF with type "Player" and a "strategy" property.
//
// Protocol (what it receives):
//   INFORM  "Id#<n>"                                   -> your id (1 or 2)
//   INFORM  "NewMatch#<id1>#<id2>[#<train|play>[#<pool>]]" -> a match starts; "train" = training series;
//                                                         <pool> = comma-separated cards of this match
//   REQUEST "Hand#<hand>#<own pile>#<opponent pile>[#<ownScore>#<oppScore>#<pointsToWin>
//            #<round>#<maxRounds>#<deckRemaining>]"    -> card lists are comma-separated
//                                                         (empty pile = empty string); the score
//                                                         fields are optional (see GameContext);
//                                                         answer INFORM "Play#<index>"
//   INFORM  "Results#<round>#<c1>,<c2>#<RES>"          -> round result
//   INFORM  "MatchOver#<winner>"                       -> 0 = no winner
 
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.Property;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;
 
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
 
public class PlayerAgent extends Agent {
 
    protected final Random random = new Random();
    protected int myId = -1;
 
    /* Strategy name; the menu can select an AI by it */
    protected String getStrategy() {
        return "random";
    }
 
    /* Decision logic. Receives the own hand, the own pile and the opponent's pile,
       and returns the index (in hand) of the card to play. */
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile) {
        return random.nextInt(hand.size());
    }
 
    /* Same decision, with the match context (scores, points to win, round...). Override this one
       when the AI needs it; by default it calls the three-argument version. */
    protected int chooseCard(List<Card> hand, List<Card> ownPile, List<Card> opponentPile,
                             GameContext context) {
        return chooseCard(hand, ownPile, opponentPile);
    }

    /* Optional learning hooks. onMatchOver receives the winner id: 1, 2, or 0;
       onTrainingComplete runs once after a train series ends and reports save success. */
    protected void onNewMatch() { }
    protected void onNewMatch(boolean training) { onNewMatch(); }
    /* The pool is empty when the referee does not send it. */
    protected void onNewMatch(boolean training, List<Card> pool) { onNewMatch(training); }
    /* After each round with two cards: own card and opponent's card. */
    protected void onRoundResult(Card ownCard, Card opponentCard) { }
    protected void onMatchOver(int winner) { }
    protected boolean onTrainingComplete() { return true; }
 
    @Override
    protected void setup() {
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        sd.setName(getLocalName());
        sd.addProperties(new Property("strategy", getStrategy()));
        dfd.addServices(sd);
        try {
            DFService.register(this, dfd);
        } catch (FIPAException e) {
            e.printStackTrace();
        }
 
        addBehaviour(new Listener());
    }
 
    @Override
    protected void takeDown() {
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            e.printStackTrace();
        }
    }
 
    /* "FIRE-7-RED,ICE-3-YELLOW" -> list of cards ("" -> empty list) */
    private static List<Card> parseCards(String s) {
        List<Card> cards = new ArrayList<>();
        if (s.isEmpty()) return cards;
        for (String c : s.split(",")) {
            cards.add(Card.parse(c));
        }
        return cards;
    }
 
    private class Listener extends CyclicBehaviour {
        @Override
        public void action() {
            ACLMessage msg = myAgent.receive();
            if (msg == null) {
                block();
                return;
            }
 
            String[] parts = msg.getContent().split("#", -1);   // -1 keeps empty piles
 
            switch (parts[0]) {
                case "Id":
                    myId = Integer.parseInt(parts[1]);
                    break;
 
                case "Hand": {
                    List<Card> hand = parseCards(parts[1]);
                    List<Card> ownPile = parseCards(parts[2]);
                    List<Card> opponentPile = parseCards(parts[3]);
 
                    GameContext context = GameContext.fromParts(parts, 4);
                    int index = chooseCard(hand, ownPile, opponentPile, context);
 
                    ACLMessage reply = msg.createReply();
                    reply.setPerformative(ACLMessage.INFORM);
                    reply.setContent("Play#" + index);
                    send(reply);
                    break;
                }
 
                case "NewMatch":
                    onNewMatch(parts.length > 3 && "train".equals(parts[3]),
                            parts.length > 4 ? parseCards(parts[4]) : new ArrayList<Card>());
                    break;
 
                case "MatchOver":
                    onMatchOver(Integer.parseInt(parts[1]));
                    break;
 
                case "TrainingComplete": {
                    ACLMessage reply = msg.createReply();
                    reply.setPerformative(ACLMessage.INFORM);
                    reply.setContent(onTrainingComplete()
                            ? "TrainingSaved" : "TrainingSaveFailed");
                    send(reply);
                    break;
                }

                case "Results": {   // Results#<round>#<card1>,<card2>#<RES>; card1 belongs to player 1
                    try {
                        List<Card> played = parseCards(parts[2]);
                        if (played.size() == 2 && (myId == 1 || myId == 2)) {
                            onRoundResult(played.get(myId - 1), played.get(2 - myId));
                        }
                    } catch (RuntimeException e) {
                        // A malformed Results message must not stop the agent.
                    }
                    break;
                }

                // Other messages are ignored by default
                default:
                    break;
            }
        }
    }
}
 