package com.maoge.tv;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

/** drpy/TVBox 的 pdfh/pdfa 选择器实现。 */
final class Pdf {

    private Pdf() {
    }

    static Elements select(String html, String selector) {
        if (html == null || html.trim().isEmpty() || selector == null) return new Elements();
        String css = cssOf(selector);
        try {
            Document doc = Jsoup.parse(html);
            if (css.trim().isEmpty()) {
                Elements one = new Elements();
                Element body = doc.body() == null ? doc : doc.body();
                one.add(body);
                return one;
            }
            return doc.select(css);
        } catch (Exception e) {
            return new Elements();
        }
    }

    static String pdfh(String html, String selector) {
        if (html == null || selector == null) return "";
        String css = cssOf(selector);
        String attr = attrOf(selector);
        try {
            Document doc = Jsoup.parse(html);
            Element el;
            if (css.trim().isEmpty()) {
                el = doc.body() == null ? doc : doc.body();
            } else {
                el = doc.selectFirst(css);
            }
            if (el == null) return "";
            if (attr.isEmpty() || "Text".equalsIgnoreCase(attr)) return el.text();
            if ("Html".equalsIgnoreCase(attr)) return el.html();
            if ("outerHtml".equalsIgnoreCase(attr)) return el.outerHtml();
            return el.attr(attr);
        } catch (Exception e) {
            return "";
        }
    }

    static String pd(String html, String selector, String base) {
        String v = pdfh(html, selector).trim();
        if (v.isEmpty()) return "";
        if (v.startsWith("http") || v.startsWith("rtmp") || v.startsWith("magnet")
                || v.startsWith("ftp") || v.startsWith("thunder")) {
            return v;
        }
        if (v.startsWith("//")) return "https:" + v;
        return Util.abs(base, v);
    }

    static String cssOf(String selector) {
        String s = selector.trim();
        int and = s.indexOf("&&");
        return and >= 0 ? s.substring(0, and).trim() : s;
    }

    static String attrOf(String selector) {
        String s = selector.trim();
        int and = s.indexOf("&&");
        return and >= 0 ? s.substring(and + 2).trim() : "";
    }
}
