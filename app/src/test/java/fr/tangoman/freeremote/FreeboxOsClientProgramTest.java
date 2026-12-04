package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * Covers the tolerant field mapping of the Freebox OS EPG payload.
 */
public final class FreeboxOsClientProgramTest {

    @Test
    public void mapsTheDocumentedFields() throws Exception {
        JSONObject object = new JSONObject();
        object.put("date", 1_700_000_000L);
        object.put("duration", 3_600L);
        object.put("title", "Le titre");
        object.put("sub_title", "Sous-titre");
        object.put("short_desc", "Court");
        object.put("long_desc", "Court et plus long");
        object.put("picture_big", "https://example.test/big.jpg");
        object.put("genre", new JSONArray().put("Série").put("Drame"));
        object.put("year", 2024);

        FreeboxOsClient.Program program = FreeboxOsClient.Program.from(object);

        assertNotNull(program);
        assertEquals("Le titre", program.title);
        assertEquals("Sous-titre", program.subtitle);
        assertEquals("Court et plus long", program.description);
        assertEquals("https://example.test/big.jpg", program.picturePath);
        assertEquals("Série, Drame", program.genre);
        assertEquals(2024, program.year);
        assertEquals(1_700_000_000_000L, program.startMillis());
        assertEquals(1_700_003_600_000L, program.endMillis());
    }

    @Test
    public void fallsBackToAlternateFieldNames() throws Exception {
        JSONObject object = new JSONObject();
        object.put("date", 100);
        object.put("duration", 60);
        object.put("name", "Fallback title");
        object.put("desc", "Fallback description");
        object.put("image", "https://example.test/image.png");

        FreeboxOsClient.Program program = FreeboxOsClient.Program.from(object);

        assertNotNull(program);
        assertEquals("Fallback title", program.title);
        assertEquals("Fallback description", program.description);
        assertEquals("https://example.test/image.png", program.picturePath);
    }

    @Test
    public void rejectsEntriesWithoutAUsableTimeWindow() throws Exception {
        JSONObject missingDuration = new JSONObject();
        missingDuration.put("date", 100);
        assertNull(FreeboxOsClient.Program.from(missingDuration));

        JSONObject missingDate = new JSONObject();
        missingDate.put("duration", 60);
        assertNull(FreeboxOsClient.Program.from(missingDate));
    }

    @Test
    public void combinesDescriptionsWithoutRepeatingText() throws Exception {
        JSONObject object = new JSONObject();
        object.put("date", 100);
        object.put("duration", 60);
        object.put("title", "T");
        object.put("short_desc", "Résumé");
        object.put("long_desc", "Résumé détaillé");

        FreeboxOsClient.Program program = FreeboxOsClient.Program.from(object);

        assertNotNull(program);
        assertEquals("Résumé détaillé", program.description);
    }
}
