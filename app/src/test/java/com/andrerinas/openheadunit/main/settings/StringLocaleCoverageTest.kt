package com.andrerinas.openheadunit.main.settings

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Ensures every translatable string in `values/strings.xml` (both `main` and `github` flavors)
 * exists in every translated `values-*` locale directory so no PR can leave a language behind.
 */
class StringLocaleCoverageTest {

    private val mainRes = File("src/main/res")
    private val githubRes = File("src/github/res")

    private fun localeDirs(resRoot: File): List<File> =
        resRoot.listFiles { f -> f.isDirectory && f.name.startsWith("values-") && File(f, "strings.xml").exists() }
            .orEmpty()
            .sortedBy { it.name }
            .filter { it.name.removePrefix("values-").matches(Regex("[a-z]{2,3}(-r[A-Z]{2})?")) }

    private fun translatableKeys(file: File, tag: String): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName(tag)
        val keys = linkedSetOf<String>()
        for (i in 0 until nodes.length) {
            val node = nodes.item(i)
            val attrs = node.attributes
            val translatable = attrs.getNamedItem("translatable")?.nodeValue
            if (translatable == "false") continue
            keys.add(attrs.getNamedItem("name").nodeValue)
        }
        return keys
    }

    private fun allKeys(file: File, tag: String): Set<String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName(tag)
        val keys = linkedSetOf<String>()
        for (i in 0 until nodes.length) {
            keys.add(nodes.item(i).attributes.getNamedItem("name").nodeValue)
        }
        return keys
    }

    @Test
    fun `main and github flavors define the exact same set of locale directories`() {
        val mainLocales = localeDirs(mainRes).map { it.name }
        val githubLocales = localeDirs(githubRes).map { it.name }
        assertTrue("Expected at least 25 locale directories, found ${mainLocales.size}", mainLocales.size >= 25)
        assertEquals("Locale directories differ between main and github flavors", mainLocales, githubLocales)
    }

    @Test
    fun `every translatable string, array, and plural in main exists in every locale`() {
        assertAllLocalesComplete(mainRes, "main")
    }

    @Test
    fun `every translatable string, array, and plural in github exists in every locale`() {
        assertAllLocalesComplete(githubRes, "github")
    }

    private fun assertAllLocalesComplete(resRoot: File, flavorName: String) {
        val tags = listOf("string", "string-array", "plurals")
        val baseFile = File(resRoot, "values/strings.xml")
        val baseByTag = tags.associateWith { translatableKeys(baseFile, it) }
        val gaps = mutableListOf<String>()
        localeDirs(resRoot).forEach { dir ->
            val localeFile = File(dir, "strings.xml")
            tags.forEach { tag ->
                val missing = baseByTag.getValue(tag) - allKeys(localeFile, tag)
                if (missing.isNotEmpty()) {
                    gaps.add("${dir.name} [$tag] (${missing.size}): ${missing.sorted().take(10).joinToString(", ")}")
                }
            }
        }
        assertTrue(
            "Missing $flavorName translations across ${gaps.size} locale/tag group(s):\n${gaps.joinToString("\n")}",
            gaps.isEmpty()
        )
    }
}
