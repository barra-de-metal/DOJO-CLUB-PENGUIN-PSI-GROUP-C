// PlayerAgent.java
// Dumb player: chooses a random card from its hand.
// It registers in the DF with type "Player" so MainAgent can find it.
//
// Protocol (what it receives):
//   INFORM  "Id#<n>"                         -> your id (1 or 2)
//   INFORM  "NewMatch#<id1>#<id2>"           -> starts a match
//   REQUEST "Hand#<card>,<card>,..."         -> your hand; respond with INFORM "Play#<index>"
//   INFORM  "Results#<round>#<c1>,<c2>#<RES>" -> result of the round
//   INFORM  "MatchOver#<winner>"            -> 0 = no winner

import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;

import java.util.Random;

public class PlayerAgent extends Agent {

    private final Random random = new Random();
    private int myId = -1;

    @Override
    protected void setup() {
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        sd.setName(getLocalName());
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

    private class Listener extends CyclicBehaviour {
        @Override
        public void action() {
            ACLMessage msg = myAgent.receive();
            if (msg == null) {
                block();
                return;
            }

            String[] parts = msg.getContent().split("#");

            switch (parts[0]) {
                case "Id":
                    myId = Integer.parseInt(parts[1]);
                    break;

                case "Hand": {
                    String[] hand = parts[1].split(",");


                    int index = random.nextInt(hand.length);   // choose a random card

                    
                    ACLMessage reply = msg.createReply();
                    reply.setPerformative(ACLMessage.INFORM);
                    reply.setContent("Play#" + index);
                    send(reply);
                    break;
                }

                // NewMatch, Results, MatchOver: a smarter agent could use these
                default:
                    break;
            }
        }
    }
}
