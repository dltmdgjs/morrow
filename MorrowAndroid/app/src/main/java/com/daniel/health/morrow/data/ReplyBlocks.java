package com.daniel.health.morrow.data;

import java.util.ArrayList;
import java.util.List;

/** Presentation-only parser: never invents nutrition, exercise or restaurant facts. */
public final class ReplyBlocks {
    public static final class Block {
        public final String kind, text;
        public Block(String kind, String text) { this.kind=kind; this.text=text; }
    }
    private ReplyBlocks() { }
    public static List<Block> parse(String content) {
        List<Block> blocks=new ArrayList<>();
        if(content==null || content.trim().isEmpty()) return blocks;
        boolean code=false;
        for(String raw:content.replace("\r","").split("\n")) {
            String line=raw.trim(); if(line.isEmpty()) continue;
            if(line.startsWith("```")) {code=!code;continue;}
            if(code) {blocks.add(new Block("text",line));continue;}
            if(line.matches("\\|?[ :|\\-]+\\|?")) continue;
            if(line.startsWith("#")) blocks.add(new Block("heading",clean(line.replaceFirst("^#{1,6}\\s*",""))));
            else if(line.startsWith("|") && line.endsWith("|")) blocks.add(new Block("table",clean(line.substring(1,line.length()-1).replaceAll("\\s*\\|\\s*","   ·   "))));
            else if(line.matches("^([-*•]|[0-9]+[.)])\\s+.*")) blocks.add(new Block("item",clean(line.replaceFirst("^([-*•]|[0-9]+[.)])\\s+",""))));
            else if(line.startsWith("**") && line.endsWith("**")) blocks.add(new Block("heading",clean(line)));
            else blocks.add(new Block("text",clean(line)));
        }
        return blocks;
    }
    private static String clean(String value) { return value.replace("**","").replace("__","").replace("`",""); }
}
