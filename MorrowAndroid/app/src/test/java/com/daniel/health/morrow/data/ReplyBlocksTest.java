package com.daniel.health.morrow.data;
import org.junit.Test;
import static org.junit.Assert.*;
public class ReplyBlocksTest {
    @Test public void preservesExplicitAmountsWithoutInventingNumbers() {var b=ReplyBlocks.parse("## 점심\n- 닭가슴살 100g\n단백질 23g");assertEquals(3,b.size());assertEquals("heading",b.get(0).kind);assertEquals("닭가슴살 100g",b.get(1).text);assertEquals("단백질 23g",b.get(2).text);}
    @Test public void readableTablesAndNumberedActions() {var b=ReplyBlocks.parse("| 운동 | 시간 |\n|---|---|\n|걷기|20분|\n1. 천천히 시작");assertEquals(3,b.size());assertEquals("table",b.get(0).kind);assertEquals("걷기   ·   20분",b.get(1).text);assertEquals("item",b.get(2).kind);}
    @Test public void plainTextAndUntrustedMarkupRemainText() {var b=ReplyBlocks.parse("<script>alert(1)</script>\n**설명**");assertEquals("<script>alert(1)</script>",b.get(0).text);assertEquals("heading",b.get(1).kind);}
    @Test public void handlesEmptyAndCode() {assertTrue(ReplyBlocks.parse(null).isEmpty());var b=ReplyBlocks.parse("```text\n# plain\n```");assertEquals("text",b.get(0).kind);assertEquals("# plain",b.get(0).text);}
}
