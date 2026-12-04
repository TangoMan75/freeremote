package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;

import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;

/**
 * Keeps the English StatusText helpers in sync with the shipped string
 * resources. The helpers exist for unit tests that run without Android
 * resources, so this test checks they still describe the same text.
 */
public final class StatusTextResourceTest {

    @Test
    public void englishHelpersMatchStringResources() throws Exception {
        Map<String, String> resources = stringResources();

        assertEquals(resources.get("status_waiting_player"), StatusText.waitingForPlayer());
        assertEquals(resources.get("status_loading_channels"), StatusText.loadingChannels());
        assertEquals(resources.get("status_no_channel_list"), StatusText.channels(0));
        assertEquals(resources.get("status_no_channel_list"), StatusText.channels(-1));
        assertEquals(resources.get("status_channels_one"), StatusText.channels(1));
        assertEquals(String.format(resources.get("status_channels_many"), 42),
                StatusText.channels(42));
        assertEquals(resources.get("status_connection_lost"), StatusText.disconnected(null));
        assertEquals(resources.get("status_connection_lost"), StatusText.disconnected("  "));
        assertEquals("Connection lost", StatusText.disconnected("Connection lost"));
    }

    private static Map<String, String> stringResources() throws Exception {
        File file = new File("src/main/res/values/strings.xml");
        Document document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder()
                .parse(file);
        NodeList nodes = document.getElementsByTagName("string");
        Map<String, String> resources = new HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element element = (Element) nodes.item(i);
            resources.put(element.getAttribute("name"), element.getTextContent());
        }
        return resources;
    }
}
