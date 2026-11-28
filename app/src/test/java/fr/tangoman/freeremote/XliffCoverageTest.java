package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guards the XLIFF pipeline: every translatable English string needs a target
 * in each language, and the printf placeholders must survive translation.
 */
public final class XliffCoverageTest {

    private static final Pattern PLACEHOLDER =
            Pattern.compile("%(?:\\d+\\$)?[sdfx]");

    @Test
    public void translationsCoverEveryTranslatableString() throws Exception {
        Map<String, String> translatable = translatableStrings();
        for (String language : new String[] {"fr", "es"}) {
            assertEquals(language + " XLIFF ids",
                    translatable.keySet(), xliffUnits(language, "source").keySet());
        }
    }

    @Test
    public void placeholdersMatchTheEnglishSource() throws Exception {
        Map<String, String> translatable = translatableStrings();
        for (String language : new String[] {"fr", "es"}) {
            Map<String, String> sources = xliffUnits(language, "source");
            for (Map.Entry<String, String> entry : sources.entrySet()) {
                assertEquals(language + " source for " + entry.getKey(),
                        translatable.get(entry.getKey()), entry.getValue());
            }
            for (Map.Entry<String, String> entry
                    : xliffUnits(language, "target").entrySet()) {
                assertEquals(language + " placeholders for " + entry.getKey(),
                        placeholders(translatable.get(entry.getKey())),
                        placeholders(entry.getValue()));
            }
        }
    }

    @Test
    public void targetsAreNotEmpty() throws Exception {
        for (String language : new String[] {"fr", "es"}) {
            for (Map.Entry<String, String> entry
                    : xliffUnits(language, "target").entrySet()) {
                assertTrue(language + " target for " + entry.getKey(),
                        !entry.getValue().trim().isEmpty());
            }
        }
    }

    private static Map<String, String> translatableStrings() throws Exception {
        Document document = parse(new File("src/main/res/values/strings.xml"));
        NodeList nodes = document.getElementsByTagName("string");
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            if (!"false".equals(element.getAttribute("translatable"))) {
                result.put(element.getAttribute("name"), element.getTextContent());
            }
        }
        return result;
    }

    private static Map<String, String> xliffUnits(String language, String tag)
            throws Exception {
        Document document = parse(new File("src/main/xliff/" + language + ".xliff"));
        NodeList units = document.getElementsByTagName("trans-unit");
        Map<String, String> result = new LinkedHashMap<>();
        for (int i = 0; i < units.getLength(); i++) {
            Element unit = (Element) units.item(i);
            NodeList values = unit.getElementsByTagName(tag);
            if (values.getLength() == 0) {
                continue;
            }
            result.put(unit.getAttribute("id"), values.item(0).getTextContent());
        }
        return result;
    }

    private static Set<String> placeholders(String value) {
        Set<String> result = new LinkedHashSet<>();
        Matcher matcher = PLACEHOLDER.matcher(value == null ? "" : value);
        while (matcher.find()) {
            result.add(matcher.group());
        }
        return result;
    }

    private static Document parse(File file) throws Exception {
        return javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(file);
    }
}
