package sk.awantech.stem.ui.theme

/**
 * The colours the desktop draws diagrams with, as pele's CSS variables. They are the iPhone's
 * values, which differ from the app tokens in places (muted, accent), so they are kept apart.
 */
fun diagramThemeCss(dark: Boolean): String {
    val vars = listOf(
        "bg" to if (dark) "#242119" else "#faf8f3",
        "fg" to if (dark) "#f0ece4" else "#23211d",
        "muted" to if (dark) "#9b948a" else "#6d675d",
        "line" to if (dark) "#9b948a" else "#6d675d",
        "surface" to if (dark) "#2e2a23" else "#fffdf9",
        "surface-alt" to if (dark) "#2f2b25" else "#efeae0",
        "border" to if (dark) "#9b948a" else "#6d675d",
        "accent" to if (dark) "#c79257" else "#9a6230",
        "critical" to "#c53030",
        "font" to "system-ui, sans-serif",
        "series-1" to if (dark) "#3987e5" else "#2a78d6",
        "series-2" to if (dark) "#d95926" else "#eb6834",
        "series-3" to if (dark) "#199e70" else "#1baf7a",
        "series-4" to if (dark) "#c98500" else "#eda100",
        "series-5" to if (dark) "#d55181" else "#e87ba4",
        "series-6" to "#008300",
        "series-7" to if (dark) "#9085e9" else "#4a3aa7",
        "series-8" to if (dark) "#e66767" else "#e34948",
    )
    return vars.joinToString(" ") { (name, value) -> "--pele-$name: $value;" }
}
