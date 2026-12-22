package sk.awantech.stem.core.mdx

import java.io.File

/** One MDX sample shared with the desktop and iOS tests. */
data class Fixture(val mdx: String, val treeJson: String, val copyMd: String)

object Fixtures {
    fun load(): Map<String, Fixture> {
        val dir = File(checkNotNull(System.getProperty("stem.mdxFixtures")) { "stem.mdxFixtures is not set" })
        fun read(name: String) = File(dir, name).readText(Charsets.UTF_8).replace("\r\n", "\n")
        return checkNotNull(dir.listFiles()) { "no fixtures in $dir" }
            .filter { it.name.endsWith(".mdx") }
            .map { it.name.removeSuffix(".mdx") }
            .sorted()
            .associateWith { Fixture(read("$it.mdx"), read("$it.tree.json"), read("$it.copy.md")) }
    }
}
