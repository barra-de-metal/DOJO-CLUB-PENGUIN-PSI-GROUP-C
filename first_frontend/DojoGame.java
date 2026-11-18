package frontend;

// DojoGame.java
// The game window (Java Swing). It only shows things and reacts to clicks:
// all the game logic lives in GameEngine / Rules.
//
// Run it from the first_frontend folder:
//   javac -d out frontend/*.java
//   java -cp out frontend.DojoGame

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ScrollPaneConstants;
import javax.swing.SwingConstants;
import javax.swing.SwingUtilities;
import java.awt.BasicStroke;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Component;
import java.awt.Cursor;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.util.List;

public class DojoGame {

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            JFrame frame = new JFrame("Dojo Club Penguin");
            frame.setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
            frame.setContentPane(new GamePanel(new GameEngine()));
            frame.pack();
            frame.setLocationRelativeTo(null);   // center of the screen
            frame.setVisible(true);
        });
    }

    // ===================================================================== colors

    static final Color BACKGROUND = new Color(0xF3E9D2);
    static final Color HAND_AREA  = new Color(0xE6D3AE);
    static final Color TEXT       = new Color(0x3E2C1C);
    static final Color SUBTEXT    = new Color(0x6B5644);

    static Color cardColor(Card.Color c) {
        switch (c) {
            case RED:    return new Color(0xE53935);
            case ORANGE: return new Color(0xFB8C00);
            case YELLOW: return new Color(0xFDD835);
            default:     return new Color(0x8E24AA);   // VIOLET
        }
    }

    static Color elementTint(Card.Element e) {
        switch (e) {
            case FIRE: return new Color(0xFFE3D9);
            case ICE:  return new Color(0xE8F7FF);
            default:   return new Color(0xDCE6FF);    // WATER
        }
    }

    static Color elementInk(Card.Element e) {
        switch (e) {
            case FIRE: return new Color(0xC62828);
            case ICE:  return new Color(0x0277BD);
            default:   return new Color(0x283593);    // WATER
        }
    }

    // ===================================================================== screen

    /**
     * The whole game screen, top to bottom:
     *   0. Score bar: which game this is + how many games each side has won
     *   1. Computer's winning pile
     *   2. Battle area: the two cards played this round + the result
     *   3. Your winning pile
     *   4. Your hand (click a card to play it)
     *   5. New game button
     */
    static class GamePanel extends JPanel {

        private final GameEngine engine;

        private final JPanel computerPile = pileRow();
        private final JPanel playerPile = pileRow();
        private final JPanel hand = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 10));
        private final JPanel computerSlot = cardSlot();
        private final JPanel playerSlot = cardSlot();
        private final JLabel roundLabel = label("Round 0", 14, false, SUBTEXT);
        private final JLabel resultLabel = label("Pick a card to start!", 18, true, TEXT);
        private final JLabel scoreLabel = label("", 16, true, Color.WHITE);

        // Counted across games, while the window stays open
        private int gameNumber = 1;
        private int playerWins = 0;
        private int computerWins = 0;
        private int draws = 0;

        GamePanel(GameEngine engine) {
            this.engine = engine;
            setLayout(new BorderLayout(0, 10));
            setBackground(BACKGROUND);
            setBorder(BorderFactory.createEmptyBorder(14, 14, 14, 14));
            // keep the result text area a fixed size so the layout doesn't jump around
            resultLabel.setPreferredSize(new Dimension(520, 52));
            resultLabel.setMaximumSize(new Dimension(520, 52));

            JPanel top = new JPanel(new BorderLayout(0, 10));
            top.setOpaque(false);
            top.add(scoreBar(), BorderLayout.NORTH);
            top.add(section("Herbert the polar bear", computerPile), BorderLayout.CENTER);
            add(top, BorderLayout.NORTH);
            add(battleArea(), BorderLayout.CENTER);

            JPanel bottom = new JPanel();
            bottom.setOpaque(false);
            bottom.setLayout(new BoxLayout(bottom, BoxLayout.Y_AXIS));
            bottom.add(section("Your pile", playerPile));
            bottom.add(Box.createVerticalStrut(10));

            hand.setBackground(HAND_AREA);
            bottom.add(section("Your hand (click a card to play it)", hand));
            bottom.add(Box.createVerticalStrut(10));

            JButton newGame = new JButton("New game");
            newGame.setAlignmentX(Component.LEFT_ALIGNMENT);
            newGame.setFont(newGame.getFont().deriveFont(Font.BOLD, 14f));
            newGame.addActionListener(e -> startNewGame());
            bottom.add(newGame);

            add(bottom, BorderLayout.SOUTH);
            refreshBoard();
        }

        // ------------------------------------------------------------- actions

        void startNewGame() {
            if (engine.getRound() > 0) {
                gameNumber++;   // only count a new game if the last one was actually played
            }
            engine.newGame();
            computerSlot.removeAll();
            playerSlot.removeAll();
            resultLabel.setText("Pick a card to start!");
            refreshBoard();
        }

        void playCard(int index) {
            if (engine.isOver()) {
                return;
            }
            GameEngine.RoundResult r = engine.playRound(index);

            computerSlot.removeAll();
            playerSlot.removeAll();
            computerSlot.add(new CardView(r.computerCard, CardView.BIG));
            playerSlot.add(new CardView(r.playerCard, CardView.BIG));

            String message;
            switch (r.result) {
                case YOU:   message = "You win the round!"; break;
                case ENEMY: message = "Herbert wins the round"; break;
                default:    message = "Tie!"; break;
            }
            if (engine.isOver()) {
                if (engine.getWinner() == GameEngine.PLAYER) {
                    playerWins++;
                    message = "You win the match!";
                } else if (engine.getWinner() == GameEngine.COMPUTER) {
                    computerWins++;
                    message = "Herbert wins the match...";
                } else {
                    draws++;
                    message = "No winner after " + GameEngine.MAX_ROUNDS + " rounds";
                }
                message = "<html><center>" + message + "<br>Press New game to play again</center></html>";
            }
            resultLabel.setText(message);
            refreshBoard();
        }

        // ------------------------------------------------------------- drawing

        /** Redraws the round number, both piles and your hand. */
        private void refreshBoard() {
            String score = "Game " + gameNumber + "     |     You " + playerWins + "  -  " + computerWins + " Herbert";
            if (draws > 0) {
                score += "  (" + draws + (draws == 1 ? " draw)" : " draws)");
            }
            scoreLabel.setText(score);
            roundLabel.setText("Round " + engine.getRound());
            fillPile(computerPile, engine.getComputerPile());
            fillPile(playerPile, engine.getPlayerPile());

            hand.removeAll();
            List<Card> cards = engine.getPlayerHand();
            for (int i = 0; i < cards.size(); i++) {
                CardView view = new CardView(cards.get(i), CardView.MEDIUM);
                if (engine.isOver()) {
                    view.setFaded(true);   // greyed out: the match is finished
                } else {
                    final int index = i;
                    view.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                    view.setToolTipText("Play " + cards.get(i));
                    view.addMouseListener(new MouseAdapter() {
                        @Override
                        public void mouseClicked(MouseEvent e) {
                            playCard(index);
                        }
                    });
                }
                hand.add(view);
            }
            revalidate();
            repaint();
        }

        private void fillPile(JPanel pile, List<Card> cards) {
            pile.removeAll();
            for (Card c : cards) {
                pile.add(new CardView(c, CardView.SMALL));
            }
        }

        /** Dark bar at the very top: "Game 3  |  You 2 - 0 Herbert" */
        private JPanel scoreBar() {
            JPanel bar = new JPanel(new BorderLayout());
            bar.setBackground(new Color(0x5D4037));
            bar.setBorder(BorderFactory.createEmptyBorder(8, 12, 8, 12));
            bar.add(scoreLabel, BorderLayout.CENTER);
            return bar;
        }

        private JPanel battleArea() {
            JPanel area = new JPanel();
            area.setOpaque(false);
            area.setLayout(new BoxLayout(area, BoxLayout.Y_AXIS));

            roundLabel.setAlignmentX(Component.CENTER_ALIGNMENT);
            resultLabel.setAlignmentX(Component.CENTER_ALIGNMENT);

            JPanel duel = new JPanel(new FlowLayout(FlowLayout.CENTER, 24, 0));
            duel.setOpaque(false);
            duel.add(namedSlot("Herbert", computerSlot));
            duel.add(label("VS", 24, true, TEXT));
            duel.add(namedSlot("You", playerSlot));

            area.setBorder(BorderFactory.createEmptyBorder(16, 0, 16, 0));
            area.add(Box.createVerticalGlue());
            area.add(roundLabel);
            area.add(Box.createVerticalStrut(8));
            area.add(duel);
            area.add(Box.createVerticalStrut(12));
            area.add(resultLabel);
            area.add(Box.createVerticalGlue());
            return area;
        }

        // ------------------------------------------------------------- small helpers

        private static JPanel pileRow() {
            JPanel row = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
            row.setOpaque(false);
            return row;
        }

        private static JPanel cardSlot() {
            JPanel slot = new JPanel(new BorderLayout());
            slot.setOpaque(false);
            slot.setPreferredSize(CardView.BIG);
            return slot;
        }

        private static JPanel namedSlot(String name, JPanel slot) {
            JPanel box = new JPanel(new BorderLayout(0, 4));
            box.setOpaque(false);
            box.add(label(name, 14, false, TEXT), BorderLayout.NORTH);
            box.add(slot, BorderLayout.CENTER);
            return box;
        }

        /** A bold title with something under it. */
        private static JPanel section(String title, JComponent content) {
            JPanel box = new JPanel(new BorderLayout(0, 4));
            box.setOpaque(false);
            box.setAlignmentX(Component.LEFT_ALIGNMENT);
            box.add(label(title, 15, true, TEXT), BorderLayout.NORTH);
            if (content == null) {
                return box;
            }
            if (content.getLayout() instanceof FlowLayout
                    && ((FlowLayout) content.getLayout()).getAlignment() == FlowLayout.LEFT) {
                // piles can get long: let them scroll sideways
                JScrollPane scroll = new JScrollPane(content,
                        ScrollPaneConstants.VERTICAL_SCROLLBAR_NEVER,
                        ScrollPaneConstants.HORIZONTAL_SCROLLBAR_AS_NEEDED);
                scroll.setBorder(null);
                scroll.setOpaque(false);
                scroll.getViewport().setOpaque(false);
                scroll.setPreferredSize(new Dimension(100, CardView.SMALL.height + 26));   // room for the scrollbar
                box.add(scroll, BorderLayout.CENTER);
            } else {
                box.add(content, BorderLayout.CENTER);
            }
            return box;
        }

        private static JLabel label(String text, int size, boolean bold, Color color) {
            JLabel l = new JLabel(text, SwingConstants.CENTER);
            l.setFont(new Font("SansSerif", bold ? Font.BOLD : Font.PLAIN, size));
            l.setForeground(color);
            return l;
        }
    }

    // ===================================================================== one card

    /**
     * One card drawn as a rounded box:
     *   border = card color (red / orange / yellow / violet)
     *   fill   = element tint, with the element name on top
     *   number = big in the middle (a star marks special cards, 10+)
     */
    static class CardView extends JComponent {

        static final Dimension SMALL  = new Dimension(44, 60);
        static final Dimension MEDIUM = new Dimension(84, 118);
        static final Dimension BIG    = new Dimension(100, 140);

        private final Card card;
        private boolean faded;

        CardView(Card card, Dimension size) {
            this.card = card;
            setPreferredSize(size);
            setMinimumSize(size);
            setMaximumSize(size);
        }

        void setFaded(boolean faded) {
            this.faded = faded;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            Graphics2D g2 = (Graphics2D) g.create();
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g2.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);

            int w = getWidth();
            int h = getHeight();
            boolean small = w < 60;
            int border = small ? 3 : 5;
            int arc = small ? 8 : 14;

            // fill + colored border
            g2.setColor(elementTint(card.element));
            g2.fillRoundRect(0, 0, w - 1, h - 1, arc, arc);
            g2.setColor(cardColor(card.color));
            g2.setStroke(new BasicStroke(border));
            g2.drawRoundRect(border / 2, border / 2, w - border, h - border, arc, arc);

            // element name on top
            String element = small ? card.element.name().substring(0, 1) : card.element.name();
            g2.setColor(elementInk(card.element));
            g2.setFont(new Font("SansSerif", Font.BOLD, small ? 11 : 13));
            drawCentered(g2, element, w, small ? h / 3 + 2 : h / 4 + 4);

            // big number in the middle
            String number = card.isSpecial() ? card.value + "★" : String.valueOf(card.value);
            g2.setColor(new Color(0x2B2B2B));
            g2.setFont(new Font("SansSerif", Font.BOLD, small ? 18 : (w >= 100 ? 40 : 34)));
            drawCentered(g2, number, w, small ? h - 12 : h * 2 / 3 + 8);

            if (faded) {
                g2.setColor(new Color(255, 255, 255, 150));
                g2.fillRoundRect(0, 0, w - 1, h - 1, arc, arc);
            }
            g2.dispose();
        }

        private static void drawCentered(Graphics2D g2, String text, int width, int baseline) {
            FontMetrics fm = g2.getFontMetrics();
            g2.drawString(text, (width - fm.stringWidth(text)) / 2, baseline);
        }
    }
}