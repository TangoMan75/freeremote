package fr.tangoman.freeremote;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class FavoriteChannelTest {

    @Test
    public void matchesTheSameChannelWhenAllFieldsAgree() {
        FavoriteChannel favorite =
                new FavoriteChannel("France 2", "2", "2", null);
        assertTrue(favorite.matches("france 2", "2", "2"));
        assertFalse(favorite.matches("France 3", "3", "3"));
    }

    @Test
    public void fallsBackToNumberAndName() {
        FavoriteChannel favorite =
                new FavoriteChannel("France 2", "2", "", null);
        assertTrue(favorite.matches("france 2", "2", null));
        assertFalse(favorite.matches("France 2", "3", null));
    }

    @Test
    public void fallsBackToNameForLegacyChannelLists() {
        FavoriteChannel favorite =
                new FavoriteChannel("France 2", "", "", null);
        assertTrue(favorite.matches("france 2", null, null));
        assertFalse(favorite.matches("France 3", null, null));
    }

    @Test
    public void equalityUsesTheSameChannelIdentityAsMatching() {
        FavoriteChannel first =
                new FavoriteChannel("France 2", "2", "2", null);
        FavoriteChannel same =
                new FavoriteChannel("France 2", "2", "2", null);
        FavoriteChannel other =
                new FavoriteChannel("France 3", "3", "3", null);

        assertEquals(first, same);
        assertEquals(first.hashCode(), same.hashCode());
        assertFalse(first.equals(other));
    }

    @Test
    public void equalityAndHashUseNumberAndNameWhenDigitsDiffer() {
        FavoriteChannel withDigits =
                new FavoriteChannel("France 2", "2", "2", null);
        FavoriteChannel withoutDigits =
                new FavoriteChannel("France 2", "2", "", null);

        assertTrue(withDigits.equals(withoutDigits));
        assertEquals(withDigits.hashCode(), withoutDigits.hashCode());
    }

    /**
     * The TV guide filter asks {@link FavoriteChannel#matches}; the add/remove
     * button uses {@link FavoriteChannel#equals}. They must agree even when
     * the same channel is stored with a differently formatted number, otherwise
     * the filter lists a channel that the detail view offers to add again.
     */
    @Test
    public void matchingRejectsWhatEqualityRejects() {
        FavoriteChannel favorite =
                new FavoriteChannel("France 2", "2", "2", null);
        FavoriteChannel formatted =
                new FavoriteChannel("France 2", "002", "2", null);

        assertFalse(favorite.equals(formatted));
        assertFalse(favorite.matches("France 2", "002", "2"));
    }
}
