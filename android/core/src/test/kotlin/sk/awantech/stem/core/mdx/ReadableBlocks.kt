package sk.awantech.stem.core.mdx

import sk.awantech.stem.core.markdown.MdBlock

/** The blocks a chat shows for a reply while every component is drawn as its readable text. */
internal fun readableBlocks(text: String): List<MdBlock> = flatten(ReplyNodes.of(text))

private fun flatten(nodes: List<ReplyNode>): List<MdBlock> = nodes.flatMap { node ->
    when (node) {
        is ReplyNode.Markdown -> node.blocks
        is ReplyNode.Component -> (node.spec as? ComponentSpec.Children)?.let { flatten(it.children) } ?: node.readable
    }
}
