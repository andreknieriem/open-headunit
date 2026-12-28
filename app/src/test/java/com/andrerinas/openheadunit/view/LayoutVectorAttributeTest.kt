package com.andrerinas.openheadunit.view

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/** Below API 21 a vector in an `android:` layout attribute crashes inflation. Scan the resources for one. */
class LayoutVectorAttributeTest {

    private val resDirs = listOf(File("src/main/res"), File("src/github/res"))
    private val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }

    private fun xmlFiles(type: String): List<File> =
        resDirs.flatMap { it.listFiles().orEmpty().toList() }
            .filter { dir -> dir.name.substringBefore('-') == type }
            .filter { dir -> (Regex("-v(\\d+)").find(dir.name)?.groupValues?.get(1)?.toInt() ?: 0) < 21 }
            .flatMap { it.listFiles { f -> f.extension == "xml" }.orEmpty().toList() }

    private fun elements(file: File): List<Element> {
        val nodes = factory.newDocumentBuilder().parse(file).getElementsByTagName("*")
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    /** (attribute name, namespace, value) of every attribute in [file]. */
    private fun attributes(file: File) = elements(file).flatMap { element ->
        val map = element.attributes
        (0 until map.length).map { map.item(it) }.map { Triple(it.nodeName, it.namespaceURI, it.nodeValue) }
    }

    private fun vectorDrawables(): Set<String> {
        val drawables = xmlFiles("drawable")
        val names = drawables
            .filter { elements(it).first().tagName in setOf("vector", "animated-vector") }
            .mapTo(mutableSetOf()) { it.nameWithoutExtension }
        do {
            val wrappers = drawables.filter { file ->
                file.nameWithoutExtension !in names &&
                    attributes(file).any { it.third.startsWith("@drawable/") && it.third.removePrefix("@drawable/") in names }
            }
            names += wrappers.map { it.nameWithoutExtension }
        } while (wrappers.isNotEmpty())
        return names
    }

    @Test
    fun `the scan finds the vector drawables`() {
        val vectors = vectorDrawables()
        assertTrue("ic_arrow_back is not among ${vectors.size} vector drawables", "ic_arrow_back" in vectors)
    }

    @Test
    fun `no layout gives a vector drawable to an android attribute`() {
        val vectors = vectorDrawables()
        val bad = xmlFiles("layout").flatMap { file ->
            attributes(file)
                .filter { it.second == "http://schemas.android.com/apk/res/android" }
                .filter { it.third.startsWith("@drawable/") && it.third.removePrefix("@drawable/") in vectors }
                .map { "${file.parentFile.name}/${file.name}: ${it.first}=${it.third}" }
        }
        assertTrue("vector drawables that crash below API 21: $bad", bad.isEmpty())
    }
}
