package app.clingy

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class ArchitectureTest {
    private val root = "app.clingy."
    private val features = setOf("schedule", "relationship", "companions", "notifications")
    private val packageLine = Regex("""(?m)^\s*package\s+([\w.]+)""")
    private val imports = Regex("""(?m)^\s*import\s+([\w.*]+)""")

    private fun violations(sources: List<String>): List<String> {
        val problems = mutableListOf<String>()
        val edges = features.associateWith { mutableSetOf<String>() }
        for (source in sources) {
            val pkg = packageLine.find(source)?.groupValues?.get(1) ?: continue
            val owner = pkg.removePrefix(root).substringBefore('.')
            for (match in imports.findAll(source)) {
                val path = match.groupValues[1]
                if (owner != "data" && path.startsWith("com.google.firebase.")) problems += path
                if (owner !in features) continue
                val target = path.removePrefix(root).substringBefore('.')
                if (path.startsWith(root) && target in features) {
                    if (owner != target) edges.getValue(owner).add(target)
                } else if (!path.startsWith("java.") && !path.startsWith("kotlin.")) {
                    problems += path
                }
            }
        }
        fun visit(name: String, parents: Set<String>) {
            if (name in parents) problems += "cycle: ${parents + name}"
            else edges.getValue(name).forEach { visit(it, parents + name) }
        }
        features.forEach { visit(it, emptySet()) }
        return problems
    }

    @Test fun productionSourcesRespectBoundaries() {
        val sources = listOf("main", "debug", "release").flatMap { variant ->
            File("src/$variant").walkTopDown().filter { it.extension in setOf("kt", "java") }
                .map { it.readText() }.toList()
        }
        assertTrue(sources.any { it.contains("package app.clingy.schedule") })
        assertEquals(emptyList<String>(), violations(sources))
    }

    @Test fun rejectsControlledViolations() {
        val invalid = listOf(
            "package app.clingy.schedule\nimport android.os.Bundle\nimport app.clingy.companions.Pet",
            "package app.clingy.companions\nimport app.clingy.schedule.Entry\nimport androidx.compose.runtime.*",
            "package app.clingy.ui\nimport com.google.firebase.firestore.FirebaseFirestore"
        )
        val errors = violations(invalid)
        assertTrue(errors.any { it.startsWith("cycle") })
        assertTrue(errors.containsAll(listOf("android.os.Bundle", "androidx.compose.runtime.*",
            "com.google.firebase.firestore.FirebaseFirestore")))
    }
}
