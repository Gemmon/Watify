package app.watify.ui.testing

import app.watify.R
import java.io.File
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

private val englishResources by lazy {
    DocumentBuilderFactory.newInstance().newDocumentBuilder()
        .parse(File("src/main/res/values/strings.xml"))
        .documentElement
}

private val stringNames by lazy {
    R.string::class.java.fields.filter { it.type == Int::class.javaPrimitiveType }
        .associate { it.getInt(null) to it.name }
}

fun testString(id: Int, vararg arguments: Any): String {
    val name = stringNames.getValue(id)
    val nodes = englishResources.getElementsByTagName("string")
    val value = (0 until nodes.length).asSequence()
        .map { nodes.item(it) as Element }
        .first { it.getAttribute("name") == name }
        .textContent.replace("\\'", "'").replace("\\\"", "\"")
    return if (arguments.isEmpty()) value else String.format(Locale.ENGLISH, value, *arguments)
}

fun testPlural(name: String, quantity: String, count: Int): String {
    val nodes = englishResources.getElementsByTagName("plurals")
    val items = (0 until nodes.length).asSequence()
        .map { nodes.item(it) as Element }
        .first { it.getAttribute("name") == name }
        .getElementsByTagName("item")
    val value = (0 until items.length).asSequence()
        .map { items.item(it) as Element }
        .first { it.getAttribute("quantity") == quantity }
        .textContent
    return String.format(Locale.ENGLISH, value, count)
}
