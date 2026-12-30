package ar.fran.bloody.reader;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.text.LineBreaker;
import android.os.Build;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextDirectionHeuristics;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.LeadingMarginSpan;
import android.text.style.MetricAffectingSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.ReplacementSpan;
import android.text.style.StrikethroughSpan;
import android.text.style.StyleSpan;
import android.text.style.SubscriptSpan;
import android.text.style.SuperscriptSpan;
import android.text.style.TypefaceSpan;
import android.text.style.UnderlineSpan;
import android.text.style.UpdateAppearance;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** A window of a chapter measured for one screen: one layout per block, and where each page starts. */
final class Pages {
    /** What the shape of a page depends on. */
    static final class Setup {
        int width, height, density1;
        float textPx, spacing;
        boolean justify, sans;
        /** In one strip: {@code wide} is what a picture may take, past the margins of the text. */
        boolean flow;
        int wide;
    }

    /** A block ready to draw. */
    static final class Item {
        Chapter.Block block;
        StaticLayout layout;
        /** A picture alone on its lines, with no layout. */
        Chapter.Picture picture;
        int x, width, height, before, after;
        /** The size of the picture in its file. */
        int[] source;
        /** A picture from side to side: it touches the ones next to it. */
        boolean bleed;

        int lines() { return layout == null ? 1 : layout.getLineCount(); }
        int top(int line) { return layout == null ? 0 : layout.getLineTop(line); }
        int bottom(int line) { return layout == null ? height : line == layout.getLineCount() - 1 ? height : layout.getLineBottom(line); }
        /** The position in the chapter where a line starts. */
        int start(int line) { return layout == null ? block.from : block.from + layout.getLineStart(line); }
    }

    /** Sizes of the pictures of a book, to leave room for them before they are decoded. */
    interface Sizes { int[] of(String path); }

    final Chapter chapter;
    final Setup setup;
    final Item[] items;
    /** Where each page starts: the item and the line. */
    private final int[] item, line;
    final int count;

    private final Page colors;

    Pages(Chapter chapter, Setup setup, Page colors, Sizes sizes) {
        this.chapter = chapter;
        this.setup = setup;
        this.colors = colors;
        List<Item> list = new ArrayList<>(chapter.blocks.size());
        Locale locale = chapter.language.isEmpty() ? null : Locale.forLanguageTag(chapter.language.replace('_', '-'));
        int run = 0;
        for (Chapter.Block b : chapter.blocks) {
            while (run < chapter.runs.size() && chapter.runs.get(run).from < b.from) run++;
            list.add(build(b, run, locale, sizes));
        }
        items = list.toArray(new Item[0]);

        int[] starts = new int[16], lines = new int[16];
        int pages = 1, y = 0, after = 0;
        for (int i = 0; i < items.length; i++) {
            Item it = items[i];
            boolean top = y == 0;
            int gap = top ? 0 : Math.max(after, it.before);
            boolean fresh = !top && (it.block.flags & Chapter.BREAK_BEFORE) != 0;
            // A heading stays with what it heads.
            if (!top && !fresh && it.block.kind == Chapter.HEADING && i + 1 < items.length) {
                Item next = items[i + 1];
                int need = gap + it.height + Math.max(it.after, next.before) + next.bottom(0);
                fresh = y + need > setup.height;
            }
            int first = 0;
            while (first < it.lines()) {
                int from = it.top(first);
                int last = first;
                while (!fresh && last < it.lines() && y + gap + it.bottom(last) - from <= setup.height) last++;
                if (last == it.lines() && !fresh) {
                    y += gap + it.bottom(last - 1) - from;
                    break;
                }
                // At the top of a page at least one line goes in, however tall.
                if (!fresh && y == 0 && last == first) last++;
                if (!fresh && last > first) {
                    y += gap + it.bottom(last - 1) - from;
                    first = last;
                    if (first == it.lines()) break;
                }
                if (pages == starts.length) {
                    starts = java.util.Arrays.copyOf(starts, pages * 2);
                    lines = java.util.Arrays.copyOf(lines, pages * 2);
                }
                starts[pages] = i;
                lines[pages] = first;
                pages++;
                y = 0;
                gap = 0;
                fresh = false;
            }
            after = it.after;
        }
        item = starts;
        line = lines;
        count = pages;
    }

    private Item build(Chapter.Block b, int firstRun, Locale locale, Sizes sizes) {
        Item it = new Item();
        it.block = b;
        float em = setup.textPx;
        int width = setup.width;
        int left = Math.min(Math.round(b.left / 100f * em), width / 4);
        int right = Math.min(Math.round(b.right / 100f * em), width / 5);
        it.x = left;
        it.width = Math.max(1, width - left - right);
        it.before = (b.flags & Chapter.CONTINUED) != 0 ? 0 : Math.round(b.before / 100f * em);
        it.after = Math.round(b.after / 100f * em);
        String text = chapter.text.substring(b.from - chapter.from, b.to - chapter.from);

        if (b.kind == Chapter.RULE) {
            it.height = Math.round(em);
            it.before = Math.max(it.before, Math.round(em / 2));
            it.after = Math.max(it.after, Math.round(em / 2));
            return it;
        }
        if (b.kind == Chapter.PICTURE) {
            Chapter.Picture p = chapter.pictures.get(b.from + text.indexOf('￼'));
            int[] size = p == null ? null : sizes.of(p.path);
            if (size != null) {
                it.picture = p;
                it.source = size;
                if (setup.flow) {
                    float full = Math.min(setup.wide, size[0] * Math.min(2f, setup.density1 / 100f));
                    if (full > it.width) {
                        it.bleed = true;
                        it.width = Math.round(full);
                        it.x = (width - it.width) / 2;
                        it.height = Math.max(1, Math.round(full * size[1] / size[0]));
                        it.before = it.after = 0;
                        return it;
                    }
                }
                // Pixels of a picture are taken as dp, never blown up past twice that.
                float w = Math.min(it.width, size[0] * Math.min(2f, setup.density1 / 100f));
                float h = w * size[1] / size[0];
                if (h > setup.height && !setup.flow) {
                    w *= setup.height / h;
                    h = setup.height;
                }
                it.x += Math.round((it.width - w) / 2);
                it.width = Math.max(1, Math.round(w));
                it.height = Math.max(1, Math.round(h));
                it.before = Math.max(it.before, Math.round(em / 2));
                it.after = Math.max(it.after, Math.round(em / 2));
                return it;
            }
            text = p == null ? " " : p.alt.isEmpty() ? " " : p.alt;
        }

        TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        paint.setTextSize(em * b.size / 100f);
        boolean heading = b.kind == Chapter.HEADING, pre = b.kind == Chapter.PRE;
        Typeface family = (b.style & Chapter.MONO) != 0 ? Typeface.MONOSPACE : setup.sans ? Typeface.SANS_SERIF : Typeface.SERIF;
        int style = ((b.style & Chapter.BOLD) != 0 ? Typeface.BOLD : 0) | ((b.style & Chapter.ITALIC) != 0 ? Typeface.ITALIC : 0);
        paint.setTypeface(Typeface.create(family, style));
        paint.setUnderlineText((b.style & Chapter.UNDERLINE) != 0);
        if ((b.style & Chapter.SMALL_CAPS) != 0) paint.setFontFeatureSettings("smcp");
        if (locale != null) paint.setTextLocale(locale);

        SpannableStringBuilder s = new SpannableStringBuilder(text);
        for (int i = firstRun; i < chapter.runs.size(); i++) {
            Chapter.Run r = chapter.runs.get(i);
            if (r.from >= b.to) break;
            int from = r.from - b.from, to = Math.min(r.to, b.to) - b.from;
            if (from < 0 || to <= from || to > s.length()) continue;
            spans(s, r, b.style, from, to);
        }
        // Pictures in the middle of the text are as tall as its line.
        for (int i = text.indexOf('￼'); i >= 0; i = text.indexOf('￼', i + 1)) {
            Chapter.Picture p = chapter.pictures.get(b.from + i);
            int[] size = p == null ? null : sizes.of(p.path);
            if (size != null) s.setSpan(new Inline(p, size), i, i + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        int indent = (b.flags & Chapter.CONTINUED) != 0 || heading || pre ? 0 : Math.round(b.indent / 100f * em);
        if (indent > 0 && b.align != 2 && b.align != 3) {
            s.setSpan(new LeadingMarginSpan.Standard(Math.min(indent, it.width / 4), 0), 0, s.length(), Spanned.SPAN_INCLUSIVE_INCLUSIVE);
        }

        boolean justified = setup.justify && !heading && !pre && (b.align == 0 || b.align == 4);
        boolean hyphens = !heading && !pre && locale != null && (b.flags & Chapter.NOHYPHEN) == 0;
        StaticLayout.Builder builder = StaticLayout.Builder.obtain(s, 0, s.length(), paint, it.width)
                .setAlignment(b.align == 2 ? Layout.Alignment.ALIGN_CENTER : b.align == 3 ? Layout.Alignment.ALIGN_OPPOSITE
                        : Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection((b.flags & Chapter.RTL) != 0 ? TextDirectionHeuristics.RTL : TextDirectionHeuristics.FIRSTSTRONG_LTR)
                .setLineSpacing(0, pre ? 1.05f : heading ? 1.05f : setup.spacing)
                .setIncludePad(false)
                .setBreakStrategy(pre || heading ? LineBreaker.BREAK_STRATEGY_SIMPLE : LineBreaker.BREAK_STRATEGY_HIGH_QUALITY)
                .setHyphenationFrequency(!hyphens ? Layout.HYPHENATION_FREQUENCY_NONE
                        : Build.VERSION.SDK_INT >= 33 ? Layout.HYPHENATION_FREQUENCY_NORMAL_FAST : Layout.HYPHENATION_FREQUENCY_NORMAL)
                .setJustificationMode(justified ? LineBreaker.JUSTIFICATION_MODE_INTER_WORD : LineBreaker.JUSTIFICATION_MODE_NONE);
        if (Build.VERSION.SDK_INT >= 28) builder.setUseLineSpacingFromFallbacks(true);
        it.layout = builder.build();
        // The layout leaves the extra leading off its last line: without it, paragraphs sit closer than lines do.
        Paint.FontMetricsInt line = paint.getFontMetricsInt();
        it.height = it.layout.getHeight() + Math.round((line.descent - line.ascent) * (it.layout.getSpacingMultiplier() - 1));
        return it;
    }

    private void spans(SpannableStringBuilder s, Chapter.Run r, int already, int from, int to) {
        int flags = r.flags, x = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE, more = flags & ~already;
        int style = ((more & Chapter.BOLD) != 0 ? Typeface.BOLD : 0) | ((more & Chapter.ITALIC) != 0 ? Typeface.ITALIC : 0);
        if (style != 0) s.setSpan(new StyleSpan(style), from, to, x);
        if ((more & Chapter.UNDERLINE) != 0) s.setSpan(new UnderlineSpan(), from, to, x);
        if ((more & Chapter.STRIKE) != 0) s.setSpan(new StrikethroughSpan(), from, to, x);
        if ((more & Chapter.MONO) != 0) s.setSpan(new TypefaceSpan("monospace"), from, to, x);
        if ((more & Chapter.SMALL_CAPS) != 0) s.setSpan(new SmallCaps(), from, to, x);
        if ((flags & (Chapter.SUP | Chapter.SUB)) != 0) {
            s.setSpan((flags & Chapter.SUP) != 0 ? new SuperscriptSpan() : new SubscriptSpan(), from, to, x);
            s.setSpan(new RelativeSizeSpan(0.72f), from, to, x);
        }
        if (r.size != 100) s.setSpan(new RelativeSizeSpan(Math.max(0.6f, Math.min(2f, r.size / 100f))), from, to, x);
        if (r.link != 0) s.setSpan(new LinkSpan(colors, r.link), from, to, x);
    }

    static final class LinkSpan extends CharacterStyle implements UpdateAppearance {
        private final Page colors;
        final int link;

        LinkSpan(Page colors, int link) {
            this.colors = colors;
            this.link = link;
        }

        @Override public void updateDrawState(TextPaint p) { p.setColor(colors.accent); }
    }

    private static final class SmallCaps extends MetricAffectingSpan {
        @Override public void updateDrawState(TextPaint p) { p.setFontFeatureSettings("smcp"); }
        @Override public void updateMeasureState(TextPaint p) { p.setFontFeatureSettings("smcp"); }
    }

    /** A small picture inside a line; the view draws its bitmap when it has it. */
    static final class Inline extends ReplacementSpan {
        final Chapter.Picture picture;
        private final int[] size;
        /** Where it was last asked to draw, filled in while the line is drawn. */
        static Painter painter;

        Inline(Chapter.Picture picture, int[] size) {
            this.picture = picture;
            this.size = size;
        }

        private int width(Paint p) {
            float h = -p.ascent() + p.descent();
            return Math.max(1, Math.round(Math.min(h * size[0] / size[1], h * 8)));
        }

        @Override public int getSize(Paint p, CharSequence text, int start, int end, Paint.FontMetricsInt fm) {
            if (fm != null) p.getFontMetricsInt(fm);
            return width(p);
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y, int bottom, Paint p) {
            if (painter != null) painter.picture(canvas, picture.path, new RectF(x, y + p.ascent(), x + width(p), y + p.descent()));
        }
    }

    interface Painter { void picture(Canvas canvas, String path, RectF into); }

    /** The position where a page starts. */
    int start(int page) {
        if (items.length == 0) return chapter.from;
        return items[item[page]].start(line[page]);
    }

    /** The position after the last one of a page. */
    int end(int page) { return page + 1 < count ? start(page + 1) : chapter.to; }

    /** The page that shows a position. */
    int pageOf(int position) {
        int low = 0, high = count - 1;
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (start(mid) <= position) low = mid;
            else high = mid - 1;
        }
        return low;
    }

    /** What a page draws: called with each block, the lines it has on the page and its top. */
    interface Visit { void item(Item it, int firstLine, int lastLine, int y); }

    void visit(int page, Visit v) {
        if (items.length == 0) return;
        int y = 0, after = 0;
        for (int i = item[page]; i < items.length; i++) {
            Item it = items[i];
            int first = i == item[page] ? line[page] : 0;
            int last = page + 1 < count && i == item[page + 1] ? line[page + 1] : it.lines();
            if (last <= first) break;
            int gap = i == item[page] ? 0 : Math.max(after, it.before);
            y += gap;
            v.item(it, first, last, y);
            y += it.bottom(last - 1) - it.top(first);
            after = it.after;
            if (page + 1 < count && i == item[page + 1]) break;
        }
    }

    // In one strip: the same pages, one under the other.

    private float[] tops;

    /** Where each page starts from the top of the window, and at the end how tall it all is. */
    private float[] tops() {
        if (tops != null) return tops;
        float[] all = new float[count + 1];
        for (int p = 0; p < count; p++) {
            float[] end = {0};
            visit(p, (it, first, last, y) -> end[0] = y + it.bottom(last - 1) - it.top(first));
            if (p + 1 < count && line[p + 1] == 0 && item[p + 1] > 0) {
                end[0] += Math.max(items[item[p + 1] - 1].after, items[item[p + 1]].before);
            }
            all[p + 1] = all[p] + end[0];
        }
        return tops = all;
    }

    float top(int page) { return tops()[page]; }

    float total() { return tops()[count]; }

    int pageAt(float y) {
        float[] t = tops();
        int low = 0, high = count - 1;
        while (low < high) {
            int mid = (low + high + 1) / 2;
            if (t[mid] <= y) low = mid;
            else high = mid - 1;
        }
        return low;
    }

    /** The position at a height of the strip and, in a picture, how far into it. */
    double[] locate(float y) {
        int page = pageAt(y);
        // Half a pixel, so that the start of a line is not the end of the one before.
        float rel = y - top(page) + 0.5f;
        double[] found = {start(page), 0};
        boolean[] done = {false};
        visit(page, (it, first, last, top) -> {
            if (done[0]) return;
            int height = it.bottom(last - 1) - it.top(first);
            done[0] = rel < top + height;
            if (it.layout == null) {
                found[0] = it.block.from;
                found[1] = Math.max(0, Math.min(1, (y - top(page) - top) / Math.max(1, height)));
            } else {
                int n = it.layout.getLineForVertical((int) (rel - top) + it.top(first));
                found[0] = it.start(Math.max(first, Math.min(last - 1, n)));
                found[1] = 0;
            }
        });
        return found;
    }

    float yOf(int position, float inside) {
        int page = pageOf(position);
        float[] found = {0};
        visit(page, (it, first, last, top) -> {
            if (it.block.from > position) return;
            if (it.layout == null) {
                found[0] = top + inside * it.height;
            } else {
                int n = it.layout.getLineForOffset(Math.min(position - it.block.from, it.layout.getText().length()));
                found[0] = top + it.top(Math.max(first, Math.min(last - 1, n))) - it.top(first);
            }
        });
        return top(page) + found[0];
    }

    boolean bleeds(boolean atEnd) { return items.length > 0 && items[atEnd ? items.length - 1 : 0].bleed; }

    /** The visible text of a page, for TalkBack and copying nothing else. */
    String text(int page) {
        int a = start(page) - chapter.from, b = end(page) - chapter.from;
        if (a < 0 || b > chapter.text.length() || b <= a) return "";
        return chapter.text.substring(a, b).replace("￼", "").replace("­", "").trim();
    }

    /** The link under a point of the page, or 0. Justified lines stretch their spaces, which the layout does not tell. */
    int linkAt(int page, float x, float y, float slop) {
        int[] found = {0};
        float[] best = {slop};
        visit(page, (it, first, last, top) -> {
            if (it.layout == null) return;
            Layout l = it.layout;
            CharSequence text = l.getText();
            if (!(text instanceof Spanned)) return;
            for (LinkSpan span : ((Spanned) text).getSpans(0, text.length(), LinkSpan.class)) {
                int from = ((Spanned) text).getSpanStart(span), to = ((Spanned) text).getSpanEnd(span);
                for (int n = Math.max(first, l.getLineForOffset(from)); n < last && l.getLineStart(n) < to; n++) {
                    int a = Math.max(from, l.getLineStart(n)), b = Math.min(to, l.getLineVisibleEnd(n));
                    if (b <= a) continue;
                    float xa = it.x + horizontal(l, n, a), xb = it.x + horizontal(l, n, b);
                    float lineTop = top + l.getLineTop(n) - it.top(first), lineBottom = top + l.getLineBottom(n) - it.top(first);
                    float dx = Math.max(0, Math.max(Math.min(xa, xb) - x, x - Math.max(xa, xb)));
                    float dy = Math.max(0, Math.max(lineTop - y, y - lineBottom));
                    float d = Math.max(dx, dy);
                    if (d <= best[0]) {
                        best[0] = d;
                        found[0] = span.link;
                    }
                }
            }
        });
        return found[0];
    }

    private float horizontal(Layout l, int n, int offset) {
        float x = offset >= l.getLineVisibleEnd(n) ? l.getLineRight(n) : l.getPrimaryHorizontal(offset);
        CharSequence text = l.getText();
        int start = l.getLineStart(n), end = l.getLineVisibleEnd(n);
        boolean stretched = setup.justify && n + 1 < l.getLineCount() && end > start && text.charAt(l.getLineEnd(n) - 1) != '\n';
        if (!stretched || l.getParagraphDirection(n) != Layout.DIR_LEFT_TO_RIGHT) return x;
        int spaces = 0, before = 0;
        for (int i = start; i < end; i++) {
            if (text.charAt(i) == ' ') {
                spaces++;
                if (i < offset) before++;
            }
        }
        float free = l.getWidth() - l.getParagraphLeft(n) - l.getLineWidth(n);
        return spaces == 0 || free <= 0 || offset >= end ? x : x + free * before / spaces;
    }

    /** The boxes of a stretch of text on a page, to mark what a search found. */
    void highlight(int page, int from, int to, Path out) {
        visit(page, (it, first, last, top) -> {
            if (it.layout == null) return;
            Layout l = it.layout;
            int a = Math.max(0, from - it.block.from), b = Math.min(l.getText().length(), to - it.block.from);
            for (int n = first; n < last; n++) {
                int s = Math.max(a, l.getLineStart(n)), e = Math.min(b, l.getLineVisibleEnd(n));
                if (e <= s) continue;
                float xa = it.x + horizontal(l, n, s), xb = it.x + horizontal(l, n, e);
                float y = top - it.top(first);
                out.addRoundRect(Math.min(xa, xb) - 2, y + l.getLineTop(n), Math.max(xa, xb) + 2, y + l.getLineBaseline(n)
                        + l.getLineDescent(n), 4, 4, Path.Direction.CW);
            }
        });
    }

    /** The size of a picture without decoding it. */
    static int[] bounds(byte[] image) {
        if (image == null) return null;
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(image, 0, image.length, o);
        return o.outWidth <= 0 || o.outHeight <= 0 || (long) o.outWidth * o.outHeight > 40_000_000L ? null : new int[] {o.outWidth, o.outHeight};
    }
}
