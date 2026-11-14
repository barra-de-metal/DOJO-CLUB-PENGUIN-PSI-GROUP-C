// DojoCards.kt
// Motor de un match (varias rondas) de un juego de cartas por elementos.
// Kotlin puro, sin Android: se puede probar por consola o con tests.
// Reglas implementadas:
//  - Fuego vence a hielo, hielo vence a agua, agua vence a fuego.
//  - Mismo elemento: gana el valor mas alto. Igual valor: empate.
//  - Mano de 5 cartas. Al jugar una, se roba otra al azar de la reserva (circular, nunca se agota).
//  - La carta ganadora va a la pila de victorias de quien gano la ronda.
//  - Empate de ronda: las dos cartas se descartan (no van a ninguna pila).
//  - Gana el match quien reuna 3 cartas de colores distintos que sean del mismo elemento,
//    o una de cada elemento. Se comprueba tras cada ronda ganada (minimo 3 rondas por logica).
//  - Las cartas 10+ existen pero de momento no tienen habilidades (solo valor alto).

import kotlinx.coroutines.runBlocking

// ---------------------------------------------------------------- MODELO

enum class Element {
    FIRE, ICE, WATER;

    fun beats(other: Element): Boolean =
        (this == FIRE && other == ICE) ||
        (this == ICE && other == WATER) ||
        (this == WATER && other == FIRE)
}

enum class CardColor { RED, ORANGE, YELLOW, VIOLET }

data class Card(val element: Element, val value: Int, val color: CardColor) {
    val isSpecial: Boolean get() = value >= 10
    override fun toString() = "$element-$value-$color"
}

// Reserva equilibrada: 3 elementos x 4 colores x (1..9 + un 10) = 120 cartas.
// Para tener menos especiales, quita alguna linea add(Card(e, 10, c)).
fun buildPool(): List<Card> = buildList {
    for (e in Element.values()) {
        for (c in CardColor.values()) {
            for (v in 1..9) add(Card(e, v, c))
            add(Card(e, 10, c))
        }
    }
}

// ---------------------------------------------------------------- REGLAS

enum class RoundResult { PLAYER1, PLAYER2, TIE }

fun resolve(c1: Card, c2: Card): RoundResult {
    if (c1.element != c2.element) {
        return if (c1.element.beats(c2.element)) RoundResult.PLAYER1 else RoundResult.PLAYER2
    }
    return when {
        c1.value > c2.value -> RoundResult.PLAYER1
        c1.value < c2.value -> RoundResult.PLAYER2
        else -> RoundResult.TIE
    }
}

fun isWin(pile: List<Card>): Boolean {
    // Tres del mismo elemento con tres colores distintos
    for (e in Element.values()) {
        val colors = pile.filter { it.element == e }.map { it.color }.toSet()
        if (colors.size >= 3) return true
    }
    // Uno de cada elemento con tres colores distintos
    val fire = pile.filter { it.element == Element.FIRE }
    val ice = pile.filter { it.element == Element.ICE }
    val water = pile.filter { it.element == Element.WATER }
    for (f in fire) for (i in ice) for (w in water) {
        if (setOf(f.color, i.color, w.color).size == 3) return true
    }
    return false
}

// Cuanto se acerca una pila a ganar: 0 a 3.
fun progress(pile: List<Card>): Int {
    var best = 0
    for (e in Element.values()) {
        best = maxOf(best, pile.filter { it.element == e }.map { it.color }.toSet().size)
    }
    var mixed = if (pile.isEmpty()) 0 else 1
    for (a in pile) for (b in pile) {
        if (a.element != b.element && a.color != b.color) {
            mixed = maxOf(mixed, 2)
            for (c in pile) {
                if (c.element != a.element && c.element != b.element &&
                    c.color != a.color && c.color != b.color) mixed = 3
            }
        }
    }
    return maxOf(best, mixed)
}

// ---------------------------------------------------------------- AGENTES

// Lo unico que un agente puede ver (nunca la mano del rival ni la reserva).
class PlayerView(
    val hand: List<Card>,
    val myPile: List<Card>,
    val opponentPile: List<Card>,
    val history: List<Pair<Card, Card>>   // (mi carta, carta del rival) de cada ronda
)

interface GameAgent {
    val name: String
    suspend fun chooseCard(view: PlayerView): Card
}

// Facil: carta al azar.
class RandomAgent : GameAgent {
    override val name = "Easy"
    override suspend fun chooseCard(view: PlayerView): Card = view.hand.random()
}

// Medio y dificil: puntua cada carta de la mano con ataque y defensa.
// Medio = (1.0, 0.0), Dificil = (1.0, 1.0), Prudente = (0.5, 1.5)...
class BalancedAgent(
    override val name: String,
    private val attackWeight: Double,
    private val defenseWeight: Double
) : GameAgent {

    override suspend fun chooseCard(view: PlayerView): Card =
        view.hand.maxByOrNull { score(it, view) }!!

    private fun score(card: Card, view: PlayerView): Double {
        // Ataque: cuanto me acerca esta carta si gano con ella
        val after = view.myPile + card
        var attack = progress(after).toDouble()
        if (isWin(after)) attack += 10

        // Defensa: que cartas necesita el rival para ganar y si mi elemento las vence
        val dangerous = Element.values().flatMap { e ->
            CardColor.values().map { c -> Card(e, 0, c) }
        }.filter { isWin(view.opponentPile + it) }

        val defense = if (dangerous.isEmpty()) 0.0
        else dangerous.count { card.element.beats(it.element) }.toDouble() / dangerous.size

        // El 0.01 * valor solo desempata a favor de la carta mas alta
        return attackWeight * attack + defenseWeight * defense * 2 + card.value * 0.01
    }
}

// Humano: la pantalla le entrega la carta pulsada. Su chooseCard espera a que llegue.
// (Descomenta cuando uses la UI.)
//
// class HumanAgent(override val name: String = "You") : GameAgent {
//     private var pending: kotlinx.coroutines.CompletableDeferred<Card>? = null
//     fun playCard(card: Card) { pending?.complete(card) }
//     override suspend fun chooseCard(view: PlayerView): Card {
//         val d = kotlinx.coroutines.CompletableDeferred<Card>()
//         pending = d
//         return d.await()
//     }
// }

// ---------------------------------------------------------------- MATCH

data class RoundRecord(
    val number: Int,
    val card1: Card,
    val card2: Card,
    val result: RoundResult
)

data class MatchResult(
    val winner: Int,                 // 1, 2, o 0 si se alcanzo el maximo de rondas
    val rounds: List<RoundRecord>,
    val pile1: List<Card>,
    val pile2: List<Card>
)

class Match(
    private val agent1: GameAgent,
    private val agent2: GameAgent,
    private val pool: List<Card> = buildPool(),
    private val maxRounds: Int = 200,
    // Aviso a la UI tras cada ronda (para pintar, pausar o ralentizar).
    private val onRound: suspend (RoundRecord) -> Unit = {}
) {
    private val hand1 = MutableList(5) { pool.random() }
    private val hand2 = MutableList(5) { pool.random() }
    private val pile1 = mutableListOf<Card>()
    private val pile2 = mutableListOf<Card>()
    private val history = mutableListOf<Pair<Card, Card>>()
    private val rounds = mutableListOf<RoundRecord>()

    suspend fun play(): MatchResult {
        for (n in 1..maxRounds) {
            val view1 = PlayerView(hand1.toList(), pile1.toList(), pile2.toList(), history.toList())
            val view2 = PlayerView(hand2.toList(), pile2.toList(), pile1.toList(),
                history.map { it.second to it.first })

            val c1 = agent1.chooseCard(view1)
            val c2 = agent2.chooseCard(view2)
            history.add(c1 to c2)

            // La carta jugada se consume y se roba otra (reserva circular)
            hand1.remove(c1); hand1.add(pool.random())
            hand2.remove(c2); hand2.add(pool.random())

            val result = resolve(c1, c2)
            val record = RoundRecord(n, c1, c2, result)
            rounds.add(record)

            when (result) {
                RoundResult.PLAYER1 -> pile1.add(c1)
                RoundResult.PLAYER2 -> pile2.add(c2)
                RoundResult.TIE -> { }   // las dos cartas se descartan
            }

            onRound(record)

            if (result == RoundResult.PLAYER1 && isWin(pile1)) return finish(1)
            if (result == RoundResult.PLAYER2 && isWin(pile2)) return finish(2)
        }
        return finish(0)
    }

    private fun finish(winner: Int) = MatchResult(winner, rounds.toList(), pile1.toList(), pile2.toList())
}

// ---------------------------------------------------------------- PRUEBAS POR CONSOLA

fun checkRules() {
    fun card(e: Element, c: CardColor, v: Int = 5) = Card(e, v, c)
    // Tres fuegos de colores distintos: gana
    check(isWin(listOf(card(Element.FIRE, CardColor.RED), card(Element.FIRE, CardColor.ORANGE),
        card(Element.FIRE, CardColor.YELLOW))))
    // Tres fuegos con un color repetido: no gana
    check(!isWin(listOf(card(Element.FIRE, CardColor.RED), card(Element.FIRE, CardColor.RED),
        card(Element.FIRE, CardColor.YELLOW))))
    // Uno de cada elemento con colores distintos: gana
    check(isWin(listOf(card(Element.FIRE, CardColor.RED), card(Element.ICE, CardColor.ORANGE),
        card(Element.WATER, CardColor.YELLOW))))
    // Uno de cada elemento con un color repetido: no gana
    check(!isWin(listOf(card(Element.FIRE, CardColor.RED), card(Element.ICE, CardColor.RED),
        card(Element.WATER, CardColor.YELLOW))))
    // Acumular mas de tres con colores repetidos puede acabar ganando al llegar un tercer color
    check(isWin(listOf(card(Element.WATER, CardColor.RED), card(Element.WATER, CardColor.RED),
        card(Element.WATER, CardColor.ORANGE), card(Element.WATER, CardColor.VIOLET))))
    // Resolucion de rondas
    check(resolve(card(Element.FIRE, CardColor.RED, 1), card(Element.ICE, CardColor.RED, 9)) == RoundResult.PLAYER1)
    check(resolve(card(Element.WATER, CardColor.RED, 3), card(Element.WATER, CardColor.RED, 7)) == RoundResult.PLAYER2)
    check(resolve(card(Element.ICE, CardColor.RED, 4), card(Element.ICE, CardColor.ORANGE, 4)) == RoundResult.TIE)
    println("Reglas OK")
}

fun main() = runBlocking {
    checkRules()

    // Un match con detalle
    val detailed = Match(BalancedAgent("Hard", 1.0, 1.0), RandomAgent()).play()
    for (r in detailed.rounds) {
        println("Ronda ${r.number}: ${r.card1} vs ${r.card2} -> ${r.result}")
    }
    println("Ganador: ${detailed.winner}  (1 = Hard, 2 = Easy, 0 = sin ganador)")
    println("Pila 1: ${detailed.pile1}")
    println("Pila 2: ${detailed.pile2}")

    // Comprobar que la dificultad se nota: mil matches
    fun versus(a: GameAgent, b: GameAgent, label: String) = runBlocking {
        val wins = IntArray(3)
        repeat(1000) { wins[Match(a, b).play().winner]++ }
        println("$label -> gana el 1: ${wins[1]}, gana el 2: ${wins[2]}, sin ganador: ${wins[0]}")
    }
    versus(BalancedAgent("Medium", 1.0, 0.0), RandomAgent(), "Medium vs Easy")
    versus(BalancedAgent("Hard", 1.0, 1.0), RandomAgent(), "Hard vs Easy")
    versus(BalancedAgent("Hard", 1.0, 1.0), BalancedAgent("Medium", 1.0, 0.0), "Hard vs Medium")
}
