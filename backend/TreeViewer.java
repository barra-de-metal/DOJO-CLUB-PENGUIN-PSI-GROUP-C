// TreeViewer.java
// Turns a tree saved by TreePolicy (tree-policy.properties) into a self-contained HTML page with a
// collapsible tree. No JADE, no libraries, no internet needed.
// Usage: java -cp . TreeViewer [tree-policy.properties] [out.html] [open-depth]

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

public final class TreeViewer {

    private static Properties p;
    private static int openDepth;
    private static final StringBuilder out = new StringBuilder();
    private static final double[] importance = new double[TreePolicy.FEATURES];

    public static void main(String[] args) throws IOException {
        Path in = Paths.get(args.length > 0 ? args[0] : "learning/tree-policy.properties");
        Path html = Paths.get(args.length > 1 ? args[1] : "tree.html");
        openDepth = args.length > 2 ? Integer.parseInt(args[2]) : 3;

        p = new Properties();
        try (Reader r = Files.newBufferedReader(in, StandardCharsets.UTF_8)) { p.load(r); }
        if (Integer.parseInt(p.getProperty("nodes", "0")) == 0) {
            System.out.println("The file has no tree yet.");
            return;
        }
        node(0, 0, "");
        Files.write(html, page(in).getBytes(StandardCharsets.UTF_8));
        System.out.println("Written " + html.toAbsolutePath());
    }

    private static void node(int id, int depth, String branch) {
        String[] t = p.getProperty("n." + id).split(",");
        if (t[0].equals("L")) {
            double v = Double.parseDouble(t[1]);
            out.append("<div class=\"leaf\" style=\"background:").append(color(v)).append("\">")
               .append(branch).append("<b>").append(String.format(java.util.Locale.US, "%+.2f", v))
               .append("</b> <small>(").append(t[2]).append(" muestras)</small></div>\n");
            return;
        }
        int f = Integer.parseInt(t[1]);
        int samples = Integer.parseInt(t[5]);
        importance[f] += samples;
        out.append("<details").append(depth < openDepth ? " open" : "").append("><summary>")
           .append(branch).append("<b>").append(TreePolicy.FEATURE_NAMES[f]).append("</b> &le; ")
           .append(String.format(java.util.Locale.US, "%.3f", Double.parseDouble(t[2])))
           .append(" <small>(").append(samples).append(")</small></summary>\n<div class=\"kids\">\n");
        node(Integer.parseInt(t[3]), depth + 1, "<span class=\"yes\">s&iacute;</span> ");
        node(Integer.parseInt(t[4]), depth + 1, "<span class=\"no\">no</span> ");
        out.append("</div></details>\n");
    }

    /* -1 (bad) red ... 0 grey ... +1 (good) green, light enough for dark text. */
    private static String color(double v) {
        double a = Math.min(1, Math.abs(v));
        int base = 235;
        int r = v < 0 ? base : (int) (base - 110 * a);
        int g = v < 0 ? (int) (base - 110 * a) : base;
        int b = (int) (base - 110 * a);
        return "rgb(" + r + "," + g + "," + b + ")";
    }

    private static String page(Path source) {
        double max = 0;
        for (double d : importance) max = Math.max(max, d);
        StringBuilder bars = new StringBuilder();
        Integer[] order = new Integer[importance.length];
        for (int i = 0; i < order.length; i++) order[i] = i;
        java.util.Arrays.sort(order, (a, b) -> Double.compare(importance[b], importance[a]));
        for (int i : order) {
            if (importance[i] == 0) continue;
            bars.append("<div class=\"bar\"><span>").append(TreePolicy.FEATURE_NAMES[i])
                .append("</span><i style=\"width:").append((int) (100 * importance[i] / max)).append("%\"></i></div>\n");
        }
        return "<!DOCTYPE html><html lang=\"es\"><head><meta charset=\"utf-8\"><title>&Aacute;rbol de decisi&oacute;n</title>"
            + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>"
            + ":root{--bg:#fff;--fg:#1d1d1f;--line:#c8c8cc;--yes:#1a7f37;--no:#b3261e;--bar:#4a7bd0}"
            + "@media(prefers-color-scheme:dark){:root{--bg:#1b1b1e;--fg:#e8e8ea;--line:#4a4a50;--yes:#5fd07a;--no:#ff8a80;--bar:#6f9be8}}"
            + "body{background:var(--bg);color:var(--fg);font:14px/1.5 system-ui,sans-serif;margin:20px;max-width:1100px}"
            + "details,.leaf{margin:2px 0}.kids{margin-left:22px;border-left:2px solid var(--line);padding-left:10px}"
            + "summary{cursor:pointer;padding:1px 4px;border-radius:4px}summary:hover{background:rgba(128,128,128,.2)}"
            + ".leaf{display:inline-block;color:#1d1d1f;padding:1px 8px;border-radius:5px;display:block;width:fit-content}"
            + ".yes{color:var(--yes);font-weight:600}.no{color:var(--no);font-weight:600}small{opacity:.65}"
            + "button{margin-right:8px;padding:4px 10px;cursor:pointer}"
            + ".bar{display:flex;align-items:center;gap:8px;margin:2px 0}.bar span{width:130px;text-align:right}"
            + ".bar i{display:block;height:12px;background:var(--bar);border-radius:3px}"
            + "</style></head><body><h2>&Aacute;rbol de decisi&oacute;n</h2>"
            + "<p>Fichero: " + source + " &middot; " + p.getProperty("nodes") + " nodos &middot; "
            + p.getProperty("matches", "?") + " partidas de entrenamiento.<br>Cada carta de la mano baja por el &aacute;rbol; "
            + "la hoja da el retorno esperado (verde = buena jugada, rojo = mala) y se juega la carta con la hoja m&aacute;s alta."
            + " Entre par&eacute;ntesis, las muestras que llegaron a cada nodo.</p>"
            + "<p><button onclick=\"document.querySelectorAll('details').forEach(d=>d.open=true)\">Expandir todo</button>"
            + "<button onclick=\"document.querySelectorAll('details').forEach(d=>d.open=false);document.querySelector('details').open=true\">Contraer</button></p>"
            + "<h3>Qu&eacute; mira m&aacute;s el &aacute;rbol</h3>" + bars + "<h3>&Aacute;rbol</h3>" + out + "</body></html>";
    }
}