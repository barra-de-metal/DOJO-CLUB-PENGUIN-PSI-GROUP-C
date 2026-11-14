// PlayerAgent.java
// Jugador tonto: elige una carta al azar de su mano.
// Se registra en el DF con tipo "Player" para que MainAgent lo encuentre.
//
// Protocolo (lo que recibe):
//   INFORM  "Id#<n>"                         -> tu id (1 o 2)
//   INFORM  "NewMatch#<id1>#<id2>"           -> empieza un match
//   REQUEST "Hand#<carta>,<carta>,..."       -> tu mano; responde INFORM "Play#<indice>"
//   INFORM  "Results#<ronda>#<c1>,<c2>#<RES>" -> resultado de la ronda
//   INFORM  "MatchOver#<ganador>"            -> 0 = sin ganador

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


                    int index = random.nextInt(hand.length);   // aqui iria la "inteligencia"

                    
                    ACLMessage reply = msg.createReply();
                    reply.setPerformative(ACLMessage.INFORM);
                    reply.setContent("Play#" + index);
                    send(reply);
                    break;
                }

                // NewMatch, Results, MatchOver: un agente mas listo los usaria
                // para recordar el historial; el aleatorio los ignora.
                default:
                    break;
            }
        }
    }
}
