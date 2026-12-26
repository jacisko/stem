package sk.awantech.stem.core.mdx

import sk.awantech.stem.core.markdown.MdBlock

/**
 * One component of a reply, with everything its view needs already parsed: the view never reads
 * raw attributes or JSON. [path] is the component's index path in the node tree, unique within
 * one reply.
 */
sealed interface ComponentSpec {
    val path: List<Int>

    data class Callout(val type: String?, val children: List<ReplyNode>, override val path: List<Int>) : ComponentSpec

    /** Its children in order; each Step among them is a [Children] named "Step". */
    data class Steps(val children: List<ReplyNode>, override val path: List<Int>) : ComponentSpec

    data class Tabs(val tabs: List<Tab>, override val path: List<Int>) : ComponentSpec

    data class Tab(val label: String?, val children: List<ReplyNode>)

    data class Collapsible(val title: String?, val children: List<ReplyNode>, override val path: List<Int>) : ComponentSpec

    /** [data] is null while no row is complete yet, or when the data cannot be read. */
    data class Chart(
        val kind: MdxChartKind,
        val title: String?,
        val unit: String?,
        val data: MdxChartData?,
        val closed: Boolean,
        override val path: List<Int>,
    ) : ComponentSpec

    data class DataTable(val caption: String?, val table: MdxTable?, val closed: Boolean, override val path: List<Int>) :
        ComponentSpec

    data class Stats(val stats: List<MdxStat>?, val closed: Boolean, override val path: List<Int>) : ComponentSpec

    /** [options] is null while no option is complete yet, or when the data cannot be read. */
    data class Compare(
        val recommend: String?,
        val options: List<CompareOption>?,
        val closed: Boolean,
        override val path: List<Int>,
    ) : ComponentSpec

    /** [recommended] when its name is the Compare's `recommend`, ignoring case and spaces around. */
    data class CompareOption(
        val name: String,
        val summary: String,
        val pros: List<String>,
        val cons: List<String>,
        val recommended: Boolean,
    )

    /** [source] is the diagram code as written so far. */
    data class Diagram(val title: String?, val source: String, val closed: Boolean, override val path: List<Int>) :
        ComponentSpec

    data class Quiz(val topic: String?, val questions: List<Question>, override val path: List<Int>) : ComponentSpec

    data class Question(val prompt: String?, val choices: List<String>, val answer: String?)

    /**
     * [key] identifies the form within its reply (prompt and field keys); a form's draft is kept
     * under the reply's own key followed by `|` and this.
     */
    data class Form(
        val prompt: String?,
        val submitLabel: String?,
        val fields: List<FormField>,
        val key: String,
        override val path: List<Int>,
    ) : ComponentSpec

    enum class FieldKind { TEXT, TEXTAREA, NUMBER, CHOICE }

    data class FormField(
        val key: String,
        val label: String,
        val kind: FieldKind,
        val options: List<String>,
        val placeholder: String? = null,
        val hint: String? = null,
        val multiple: Boolean = false,
        /** An "Other…" choice with a text field of its own. */
        val other: Boolean = false,
    )

    /** Suggested follow-ups, at most four; shown only once [closed]. */
    data class Replies(val texts: List<String>, val closed: Boolean, override val path: List<Int>) : ComponentSpec

    data class FactChange(val readable: List<MdBlock>, override val path: List<Int>) : ComponentSpec

    /**
     * A tag drawn as its content: unknown tags, parts shown outside their parent (a Step), and a
     * Quiz, Form or Tabs without the parts that make it one.
     */
    data class Children(val name: String, val children: List<ReplyNode>, override val path: List<Int>) : ComponentSpec
}
