package frontend;

/*
 * JadeGameBridge.java
 *
 * Optional JADE integration for the Swing frontend. This class is a JADE Agent:
 * it discovers agents that advertise the "Player" DF service, reads the "strategy"
 * property registered by PlayerAgent, sends Hand requests, and receives Play replies.
 *
 * The bridge deliberately does not replace the local GameEngine. If no JADE platform
 * or PlayerAgents are available, DojoGame continues using the local strategies.
 * When a PlayerAgent is available, the UI can use the bridge as the decision source.
 */

import jade.core.AID;
import jade.core.Agent;
import jade.core.behaviours.CyclicBehaviour;
import jade.core.behaviours.TickerBehaviour;
import jade.domain.DFService;
import jade.domain.FIPAException;
import jade.domain.FIPAAgentManagement.DFAgentDescription;
import jade.domain.FIPAAgentManagement.Property;
import jade.domain.FIPAAgentManagement.ServiceDescription;
import jade.lang.acl.ACLMessage;
import jade.wrapper.AgentController;
import jade.wrapper.ContainerController;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public class JadeGameBridge extends Agent {

    public static final long REPLY_TIMEOUT_MS = 5000;

    /** A thread-safe description of one discovered backend PlayerAgent. */
    public static class DiscoveredAgent {
        public final AID aid;
        public final String name;
        public final String strategy;

        public DiscoveredAgent(AID aid, String name, String strategy) {
            this.aid = aid;
            this.name = name;
            this.strategy = strategy;
        }

        @Override
        public String toString() {
            return name + " [" + strategy + "]";
        }
    }

    private static volatile JadeGameBridge instance;
    private volatile List<DiscoveredAgent> discovered =
            Collections.unmodifiableList(new ArrayList<>());
    private final ConcurrentHashMap<String, CompletableFuture<Integer>> pendingReplies =
            new ConcurrentHashMap<>();

    /**
     * Starts a non-main JADE container and creates this bridge agent. The frontend
     * can join an existing platform on the default host/port, or create one if it
     * is the first container running.
     */
    public static void start() {
        try {
            jade.core.Runtime runtime = jade.core.Runtime.instance();
            jade.core.Profile profile = new jade.core.ProfileImpl();
            profile.setParameter(jade.core.Profile.MAIN, "false");
            ContainerController container = runtime.createAgentContainer(profile);
            AgentController controller =
                    container.createNewAgent("frontend-bridge", "frontend.JadeGameBridge", null);
            controller.start();
        } catch (Exception e) {
            System.err.println("Frontend JADE bridge unavailable: " + e.getMessage());
        }
    }

    public static List<DiscoveredAgent> getDiscoveredAgents() {
        JadeGameBridge bridge = instance;
        if (bridge == null) return Collections.emptyList();
        return bridge.discovered;
    }

    public static JadeGameBridge getInstance() {
        return instance;
    }

    @Override
    protected void setup() {
        instance = this;
        addBehaviour(new TickerBehaviour(this, 1000) {
            @Override
            protected void onTick() {
                refreshPlayerList();
            }
        });
        addBehaviour(new CyclicBehaviour(this) {
            @Override
            public void action() {
                ACLMessage message = myAgent.receive();
                if (message == null) {
                    block();
                    return;
                }

                if (message.getPerformative() == ACLMessage.INFORM
                        && message.getContent() != null
                        && message.getContent().startsWith("Play#")) {
                    try {
                        int index = Integer.parseInt(
                                message.getContent().substring("Play#".length()));
                        CompletableFuture<Integer> future =
                                pendingReplies.remove(message.getSender().getName());
                        if (future != null) future.complete(index);
                    } catch (RuntimeException ignored) {
                        // Invalid replies are converted to card index zero by requestPlay().
                    }
                }
            }
        });
    }

    @Override
    protected void takeDown() {
        if (instance == this) instance = null;
    }

    /** Refreshes the immutable list by searching the JADE Directory Facilitator. */
    private void refreshPlayerList() {
        try {
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription service = new ServiceDescription();
            service.setType("Player");
            template.addServices(service);

            DFAgentDescription[] results = DFService.search(this, template);
            List<DiscoveredAgent> updated = new ArrayList<>();
            for (DFAgentDescription description : results) {
                updated.add(new DiscoveredAgent(
                        description.getName(),
                        description.getName().getLocalName(),
                        readStrategy(description)));
            }
            discovered = Collections.unmodifiableList(updated);
        } catch (FIPAException e) {
            System.err.println("Unable to discover JADE PlayerAgents: " + e.getMessage());
        }
    }

    /** Reads the strategy property registered in the backend PlayerAgent DF entry. */
    private String readStrategy(DFAgentDescription description) {
        Iterator<?> services = description.getAllServices();
        while (services.hasNext()) {
            Object serviceObject = services.next();
            if (!(serviceObject instanceof ServiceDescription)) continue;
            ServiceDescription service = (ServiceDescription) serviceObject;
            Iterator<?> properties = service.getAllProperties();
            while (properties.hasNext()) {
                Object propertyObject = properties.next();
                if (propertyObject instanceof Property) {
                    Property property = (Property) propertyObject;
                    if ("strategy".equals(property.getName())) {
                        return String.valueOf(property.getValue());
                    }
                }
            }
        }
        return "unknown";
    }

    /**
     * Sends the same Hand ACL request used by backend MainAgent and waits for
     * Play#<index> asynchronously. Invalid or timed-out replies return 0.
     */
    public CompletableFuture<Integer> requestPlay(
            AID agent,
            List<Card> hand,
            List<Card> ownPile,
            List<Card> opponentPile,
            java.util.concurrent.Executor executor) {
        CompletableFuture<Integer> future = new CompletableFuture<>();
        pendingReplies.put(agent.getName(), future);

        executor.execute(() -> {
            ACLMessage request = new ACLMessage(ACLMessage.REQUEST);
            request.addReceiver(agent);
            request.setContent("Hand#" + join(hand) + "#"
                    + join(ownPile) + "#" + join(opponentPile));
            send(request);
        });

        CompletableFuture<Integer> timeoutFuture =
                future.orTimeout(REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        return timeoutFuture.exceptionally(error -> {
            pendingReplies.remove(agent.getName());
            return 0;
        });
    }

    /** Converts a card list to the comma-separated backend ACL representation. */
    private static String join(List<Card> cards) {
        if (cards.isEmpty()) return "";
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < cards.size(); i++) {
            if (i > 0) result.append(',');
            result.append(cards.get(i));
        }
        return result.toString();
    }
}
