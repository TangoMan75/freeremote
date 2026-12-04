package fr.tangoman.freeremote;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.List;

public final class AppCatalogTest {

    @Test
    public void freeboxPlayerCatalogHasLabeledEntries() {
        List<AppCatalog.Entry> entries = AppCatalog.forType(Device.Type.FREEBOX_HID);
        assertFalse(entries.isEmpty());
        for (AppCatalog.Entry entry : entries) {
            assertTrue(entry.labelRes != 0);
            assertNotNull(entry.appKey);
            assertFalse(entry.appKey.isEmpty());
            assertTrue("Missing HID key " + entry.appKey,
                    FreeboxHidClient.hasKey(entry.appKey));
        }
    }

    @Test
    public void androidTvCatalogHasLinksAndKeys() {
        List<AppCatalog.Entry> entries = AppCatalog.forType(Device.Type.ANDROID_TV);
        assertFalse(entries.isEmpty());
        boolean hasLink = false;
        boolean hasKey = false;
        for (AppCatalog.Entry entry : entries) {
            assertTrue(entry.labelRes != 0);
            hasLink |= entry.isAppLink();
            hasKey |= entry.isAppKey() || entry.keyCode != 0;
        }
        assertTrue(hasLink);
        assertTrue(hasKey);
    }

    @Test
    public void legacyFreeboxHasNoAppCatalog() {
        assertTrue(AppCatalog.forType(Device.Type.FREEBOX).isEmpty());
    }
}
