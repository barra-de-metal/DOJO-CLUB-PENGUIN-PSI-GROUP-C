package frontend;

/*
 * JadeGameBridge.java
 *
 * JADE integration for the Swing frontend. This bridge discovers registered
 * PlayerAgents and the MainAgent controller, sends GUI commands to MainAgent,
 * and forwards its authoritative game events to the Swing board.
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
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingQueue;

public class JadeGameBridge extends Agent {

    private static final String CONTROLLER_SERVICE_TYPE = "DojoController";

    /** Receives authoritative game events emitted by the backend MainAgent. */
    public interface GuiEventListener {
        void onGuiEvent(String content);
    }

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
    private volatile AID mainAgent;
    private volatile boolean discoveryRequested;
    private static final CopyOnWriteArrayList<GuiEventListener> guiListeners =
            new CopyOnWriteArrayList<>();
    private final BlockingQueue<ACLMessage> outboundMessages = new LinkedBlockingQueue<>();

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
                refreshMainAgent();
            }
        });
        addBehaviour(new TickerBehaviour(this, 20) {
            @Override
            protected void onTick() {
                if (discoveryRequested) {
                    discoveryRequested = false;
                    refreshPlayerList();
                    refreshMainAgent();
                }
                ACLMessage message;
                while ((message = outboundMessages.poll()) != null) {
                    send(message);
                }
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
                        && message.getContent().startsWith("GUI_")
                        && mainAgent != null
                        && mainAgent.equals(message.getSender())) {
                    for (GuiEventListener listener : guiListeners) {
                        listener.onGuiEvent(message.getContent());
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

    /** Finds the MainAgent that advertises the GUI controller service. */
    private void refreshMainAgent() {
        try {
            DFAgentDescription template = new DFAgentDescription();
            ServiceDescription service = new ServiceDescription();
            service.setType(CONTROLLER_SERVICE_TYPE);
            template.addServices(service);
            DFAgentDescription[] results = DFService.search(this, template);
            mainAgent = results.length == 0 ? null : results[0].getName();
        } catch (FIPAException e) {
            System.err.println("Unable to discover the Dojo MainAgent: " + e.getMessage());
        }
    }

    public static AID getMainAgentAID() {
        JadeGameBridge bridge = instance;
        return bridge == null ? null : bridge.mainAgent;
    }

    /** Requests an early DF refresh; the periodic ticker performs the JADE search. */
    public static void requestDiscoveryRefresh() {
        JadeGameBridge bridge = instance;
        if (bridge != null) bridge.discoveryRequested = true;
    }

    public static void addGuiEventListener(GuiEventListener listener) {
        if (listener != null) guiListeners.addIfAbsent(listener);
    }

    public static void removeGuiEventListener(GuiEventListener listener) {
        guiListeners.remove(listener);
    }

    /**
     * Requests that the MainAgent run a complete series. The backend remains
     * responsible for selecting cards, dealing, resolving rounds, and scoring.
     */
    public String startMainAgentSeries(boolean humanVsAI, AID player1, AID player2,
                                       int matches) {
        AID controller = mainAgent;
        if (controller == null) {
            throw new IllegalStateException("No MainAgent GUI controller is available");
        }
        if (player1 == null || (!humanVsAI && player2 == null)) {
            throw new IllegalArgumentException("Select registered JADE PlayerAgents first");
        }

        String session = UUID.randomUUID().toString();
        ACLMessage request = new ACLMessage(ACLMessage.SUBSCRIBE);
        request.addReceiver(controller);
        request.setContent("GUI_START#" + session + "#"
                + (humanVsAI ? "HUMAN_AI" : "AI_AI") + "#"
                + player1.getName() + "#"
                + (humanVsAI ? "-" : player2.getName()) + "#" + matches);
        outboundMessages.offer(request);
        return session;
    }

    /** Sends a human's chosen hand index to the currently active MainAgent match. */
    public void submitHumanPlay(String session, int matchNumber, int roundNumber, int index) {
        AID controller = mainAgent;
        if (controller == null) {
            throw new IllegalStateException("The MainAgent connection was lost");
        }
        ACLMessage play = new ACLMessage(ACLMessage.INFORM);
        play.addReceiver(controller);
        play.setContent("GUI_PLAY#" + session + "#" + matchNumber + "#"
                + roundNumber + "#" + index);
        outboundMessages.offer(play);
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

}
