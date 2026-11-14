package agents;

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.domain.FIPAException;
import jade.lang.acl.ACLMessage;

import java.util.concurrent.ThreadLocalRandom;



import java.util.Random;

// A simple player that joins the tournament and responds randomly to the coordinator.
public class RandomAgent extends Agent {

    // Runtime state of the agent for the current match lifecycle.
    private State state;
    private AID mainAgent;
    private int myId, opponentId;
    private int R, P;
    private float N;
    private ACLMessage msg;

    protected void setup() {
        state = State.s0NoConfig;

        // Register in the yellow pages as a player.
        DFAgentDescription dfd = new DFAgentDescription();
        dfd.setName(getAID());
        ServiceDescription sd = new ServiceDescription();
        sd.setType("Player");
        sd.setName("Game");
        dfd.addServices(sd);
        try {
            DFService.register(this, dfd);
        } catch (FIPAException fe) {
            fe.printStackTrace();
        }
        addBehaviour(new Play());
        System.out.println("RandomAgent " + getAID().getName() + " is ready.");

    }

    protected void takeDown() {
        // Deregister from the yellow pages when the agent stops.
        try {
            DFService.deregister(this);
        } catch (FIPAException e) {
            e.printStackTrace();
        }
        System.out.println("RandomPlayer " + getAID().getName() + " terminating.");
    }



    // Different states of the interaction with the central game coordinator.
    private enum State {
        s0NoConfig, s1AwaitingGame, s2Round, s3AwaitingResult
    }

    // Repeatedly receives incoming messages and reacts according to the current protocol state.
    private class Play extends CyclicBehaviour {
        
        Random random = new Random();

        @Override
        public void action() {
            //System.out.println(getAID().getName() + ":" + state.name());
            msg = blockingReceive();
            if (msg == null) return;

            // Agent logic based on the current state.
            switch (state) {
                case s0NoConfig:
                    // If INFORM Id#_#_,_,_ PROCESS SETUP --> go to state 1
                    // Else ERROR
                    if (msg.getContent().startsWith("Id#") && msg.getPerformative() == ACLMessage.INFORM) {
                        boolean parametersUpdated = false;
                        try {
                            parametersUpdated = validateSetupMessage(msg);
                        } catch (NumberFormatException e) {
                            //System.out.println(getAID().getName() + ":" + state.name() + " - Bad message");
                        }
                        if (parametersUpdated) state = State.s1AwaitingGame;

                    } else {
                        //System.out.println(getAID().getName() + ":" + state.name() + " - Unexpected message");
                    }
                    break;

                case s1AwaitingGame:
                    // If INFORM NEWGAME#_,_ PROCESS NEWGAME --> go to state 2
                    // If INFORM Id#_#_,_,_ PROCESS SETUP --> stay at s1
                    // Else ERROR
                    if (msg.getPerformative() == ACLMessage.INFORM) {
                        if (msg.getContent().startsWith("Id#")) { // Game settings updated
                            try {
                                validateSetupMessage(msg);
                            } catch (NumberFormatException e) {
                                //System.out.println(getAID().getName() + ":" + state.name() + " - Bad message");
                            }
                        } else if (msg.getContent().startsWith("NewGame#")) {
                            boolean gameStarted = false;
                            try {
                                gameStarted = validateNewGame(msg.getContent());
                            } catch (NumberFormatException e) {
                                //System.out.println(getAID().getName() + ":" + state.name() + " - Bad message");
                            }
                            if (gameStarted) state = State.s2Round;
                        }
                    } else {
                        //System.out.println(getAID().getName() + ":" + state.name() + " - Unexpected message");
                    }
                    break;



                case s2Round:
                    // If REQUEST POSITION --> INFORM POSITION --> go to state 3
                    // If INFORM CHANGED stay at state 2
                    // If INFORM ENDGAME go to state 1
                    // Else error
                    if (msg.getPerformative() == ACLMessage.REQUEST && msg.getContent().startsWith("Action")) {
                        ACLMessage reply = new ACLMessage(ACLMessage.INFORM);
                        reply.addReceiver(mainAgent);
                        // C = cooperate, D = defect


                        /* 
                        try { Thread.sleep(2000); // Simulate thinking time (for testing purposes)
                        
                        }catch(InterruptedException e) { e.printStackTrace(); }
                        */


                        reply.setContent("Position#" + (random.nextBoolean() ? "C" : "D"));
                        //System.out.println(getAID().getName() + " sent " + reply.getContent());
                        send(reply);
                        state = State.s3AwaitingResult;
                    } else if (msg.getPerformative() == ACLMessage.INFORM && msg.getContent().startsWith("Changed#")) {
                        // Process changed message, in this case nothing.
                    } else if (msg.getPerformative() == ACLMessage.INFORM && msg.getContent().startsWith("GameOver")) {
                        state = State.s1AwaitingGame;
                    } else {
                        //System.out.println(getAID().getName() + ":" + state.name() + " - Unexpected message:" + msg.getContent());
                    }
                    break;
                case s3AwaitingResult:
                    // If INFORM RESULTS --> go to state 2
                    // If INFORM ENDGAME (aborted match) --> go to state 1
                    // Else error
                    if (msg.getPerformative() == ACLMessage.INFORM && msg.getContent().startsWith("Results#")) {
                        // Process results.
                        state = State.s2Round;
                    } else if (msg.getPerformative() == ACLMessage.INFORM && msg.getContent().startsWith("EndGame")) {
                        state = State.s1AwaitingGame;
                    } else {
                        System.out.println(getAID().getName() + ":" + state.name() + " - Unexpected message");
                    }
                    break;
            }
        }

        /**
         * Validates and extracts the parameters from the setup message.
         * Format: Id#<id>#N,R,P
         *
         * @param msg ACLMessage to process
         * @return true on success, false on failure
         */
        private boolean validateSetupMessage(ACLMessage msg) throws NumberFormatException {
            int tR, tP, tMyId;
            float tN;
            String msgContent = msg.getContent();

            String[] contentSplit = msgContent.split("#");
            if (contentSplit.length != 3) return false;
            if (!contentSplit[0].equals("Id")) return false;
            tMyId = Integer.parseInt(contentSplit[1]);

            String[] parametersSplit = contentSplit[2].split(",");
            if (parametersSplit.length != 3) return false;
            tP = Integer.parseInt(parametersSplit[0]);
            tR = Integer.parseInt(parametersSplit[1]);
            tN = Float.parseFloat(parametersSplit[2]);

            // At this point everything should be fine, updating class variables.
            mainAgent = msg.getSender();
            N = tN;
            R = tR;
            P = tP;
            myId = tMyId;
            return true;
        }

        /**
         * Processes the contents of the New Game message.
         * @param msgContent Content of the message
         * @return true if the message is valid
         */
        public boolean validateNewGame(String msgContent) {
            int msgId0, msgId1;
            String[] contentSplit = msgContent.split("#");
            if (contentSplit.length != 3) return false;
            if (!contentSplit[0].equals("NewGame")) return false;
            msgId0 = Integer.parseInt(contentSplit[1]);
            msgId1 = Integer.parseInt(contentSplit[2]);
            if (myId == msgId0) {
                opponentId = msgId1;
                return true;
            } else if (myId == msgId1) {
                opponentId = msgId0;
                return true;
            }
            return false;
        }
    }
}