package com.daniel.health.morrow.data;

import org.junit.Test;
import static org.junit.Assert.*;

public final class MenuSourceLinksTest {
    @Test public void permitsOrdinaryHttpsMenuPagesWithoutOpeningThem() {
        assertEquals("https://menu.example/nutrition?a=1#menu", MenuSourceLinks.safeUrl(" https://menu.example/nutrition?a=1#menu "));
        assertEquals("menu.example", MenuSourceLinks.host("https://menu.example/menu"));
    }
    @Test public void rejectsExecutableAndUnencryptedSchemes() {
        for (String url : new String[]{"intent://menu#Intent;end", "javascript:alert(1)", "http://menu.example",
                "file:///private/menu", "data:text/html,menu", "//menu.example/nutrition"})
            assertNull(MenuSourceLinks.safeUrl(url));
    }
    @Test public void rejectsCredentialedMalformedAndNonBrowserPortDestinations() {
        for (String url : new String[]{"https://user:secret@menu.example/", "https://menu.example@evil.example/",
                "https://menu.example\\@evil.example", "https:menu.example", "https://menu.example:22/",
                "https://menu.example/\nheader", null, ""})
            assertNull(MenuSourceLinks.safeUrl(url));
    }
}
