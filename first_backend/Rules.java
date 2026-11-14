// Rules.java
// Reglas del juego, sin nada de JADE: se pueden probar por separado.

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

public final class Rules {

    private Rules() {}

    public enum Result { ENEMY, YOU, TIE }

    // Reserva equilibrada: 3 elementos x 4 colores x (1..9 + un 10) = 120 cartas.
    // Las cartas 10 existen pero de momento no tienen efecto (solo valor alto).
    public static List<Card> buildPool() {
        List<Card> pool = new ArrayList<>();
        for (Card.Element e : Card.Element.values()) {
            for (Card.Color c : Card.Color.values()) {
                for (int v = 1; v <= 10; v++) {
                    pool.add(new Card(e, v, c));
                }
            }
        }
        return pool;
    }

    // Distinto elemento: manda la jerarquia. Mismo elemento: gana el valor mas alto.
    public static Result resolve(Card c1, Card c2) {
        if (c1.element != c2.element) {
            return c1.element.beats(c2.element) ? Result.ENEMY : Result.YOU;
        }
        if (c1.value > c2.value) return Result.ENEMY;
        if (c1.value < c2.value) return Result.YOU;
        return Result.TIE;
    }

    // Victoria: 3 colores distintos del mismo elemento, o una carta de cada elemento
    // con 3 colores distintos. La pila puede tener mas de 3 cartas.
    public static boolean isWin(List<Card> pile) {
        // Tres del mismo elemento con tres colores distintos
        for (Card.Element e : Card.Element.values()) {
            Set<Card.Color> colors = EnumSet.noneOf(Card.Color.class);
            for (Card c : pile) {
                if (c.element == e) colors.add(c.color);
            }
            if (colors.size() >= 3) return true;
        }
        // Una de cada elemento con tres colores distintos
        for (Card f : pile) {
            if (f.element != Card.Element.FIRE) continue;
            for (Card i : pile) {
                if (i.element != Card.Element.ICE) continue;
                for (Card w : pile) {
                    if (w.element != Card.Element.WATER) continue;
                    if (f.color != i.color && f.color != w.color && i.color != w.color) return true;
                }
            }
        }
        return false;
    }
}
