package com.aphex3k.eo1;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.junit.Test;

/** The phone page's {@code POST /settings} {"schedules": [...]} shape check. */
public class WebServerDaypartsTest {

    private static JsonArray check(String json) {
        return WebServer.validateDayparts(JsonParser.parseString(json));
    }

    @Test
    public void aWellFormedListSurvivesAndParsesAsConfiguration() {
        JsonArray out = check("[{\"name\":\"Morning\",\"when\":[\"* 6-8 * * *\"],"
                + "\"weights\":{\"nyt\":3,\"photos\":1},\"holdMinutes\":{\"nyt\":15}},"
                + "{\"weights\":{\"photos\":1}}]");
        assertNotNull(out);
        assertEquals(2, out.size());
        JsonObject cfg = new JsonObject();
        cfg.add("schedules", out);
        Configuration c = new Gson().fromJson(cfg, Configuration.class);
        assertEquals("Morning", c.schedules.get(0).name);
        assertEquals(3.0, c.schedules.get(0).weights.get("nyt"), 0);
        assertEquals(15.0, c.schedules.get(0).holdMinutes.get("nyt"), 0);
        assertTrue(c.schedules.get(1).isDefault());
    }

    @Test
    public void unknownFieldsAreDroppedAndBlankNamesOmitted() {
        JsonArray out = check("[{\"name\":\"  \",\"evil\":1,\"weights\":{\"photos\":1}}]");
        assertNotNull(out);
        JsonObject d = out.get(0).getAsJsonObject();
        assertFalse(d.has("evil"));
        assertFalse(d.has("name"));
    }

    @Test
    public void anEmptyListClearsTheDayparts() {
        assertEquals(0, check("[]").size());
    }

    @Test
    public void wrongShapesAreRefused() {
        assertNull(check("{}"));
        assertNull(check("[1]"));
        assertNull(check("[{\"when\":\"* 6 * * *\"}]"));
        assertNull(check("[{\"when\":[\"* 6 * *\"]}]"));
        assertNull(check("[{\"when\":[\"* 6 * * * ; rm\"]}]"));
        assertNull(check("[{\"weights\":{\"photos\":-1}}]"));
        assertNull(check("[{\"weights\":{\"photos\":\"lots\"}}]"));
        assertNull(check("[{\"weights\":{\"no spaces\":1}}]"));
        assertNull(check("[{\"holdMinutes\":{\"nyt\":1e9}}]"));
        StringBuilder many = new StringBuilder("[");
        for (int i = 0; i <= WebServer.MAX_DAYPARTS; i++) {
            many.append(i == 0 ? "" : ",").append("{}");
        }
        assertNull(check(many.append("]").toString()));
    }
}
