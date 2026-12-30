package ar.fran.bloody.music;

import android.content.Intent;
import android.graphics.drawable.RippleDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import ar.fran.bloody.R;
import ar.fran.bloody.Ui;

/** What is playing, at the bottom of the library: tap for the player. */
final class MiniPlayer extends LinearLayout {
    private final MusicActivity a;
    private final Views.Cover cover;
    private final TextView title, under;
    private final ImageView toggle, next;
    private boolean shownPlaying;

    MiniPlayer(MusicActivity a) {
        super(a);
        this.a = a;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        RippleDrawable back = Ui.tile(a);
        setBackground(back);
        setPadding(Ui.dp(a, 10), Ui.dp(a, 8), Ui.dp(a, 8), Ui.dp(a, 8));
        cover = new Views.Cover(a, R.drawable.ic_note, 48) {
            @Override protected void onMeasure(int w, int h) {
                setMeasuredDimension(Ui.dp(a, 48), Ui.dp(a, 48));
            }
        };
        // On a narrow phone the name needs that room more.
        if (a.getResources().getConfiguration().screenWidthDp < 360) cover.setVisibility(GONE);
        addView(cover);
        LinearLayout texts = Views.column(a);
        title = Ui.body(a, "");
        title.setTypeface(Ui.strong(a));
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        under = Ui.detail(a, "");
        under.setMaxLines(1);
        under.setEllipsize(TextUtils.TruncateAt.END);
        texts.addView(title);
        texts.addView(under);
        LayoutParams l = new LayoutParams(0, -2, 1);
        l.setMargins(Ui.dp(a, 12), 0, Ui.dp(a, 8), 0);
        addView(texts, l);
        toggle = Views.round(a, R.drawable.ic_play, a.getString(R.string.play), true, 28, v -> a.player().toggle());
        addView(toggle, new LayoutParams(Ui.dp(a, 56), Ui.dp(a, 56)));
        next = Views.round(a, R.drawable.ic_next, a.getString(R.string.next), false, 28, v -> {
            if (a.player().book != null) a.player().skip(30_000);
            else a.player().next(true, false);
        });
        addView(next, new LayoutParams(Ui.dp(a, 56), Ui.dp(a, 56)));
        setOnClickListener(v -> a.startActivity(new Intent(a, PlayerActivity.class)));
        setFocusable(true);
    }

    @Override public void setLayoutParams(android.view.ViewGroup.LayoutParams params) {
        if (params instanceof LinearLayout.LayoutParams) {
            int m = Ui.dp(getContext(), 8);
            ((LinearLayout.LayoutParams) params).setMargins(m, m, m, m);
        }
        super.setLayoutParams(params);
    }

    private final Runnable coverIn = this::show;

    void show() {
        Player p = a.player();
        Song s = p.song();
        setVisibility(s == null ? View.GONE : View.VISIBLE);
        if (s == null) return;
        if (!TextUtils.equals(title.getText(), s.title)) title.setText(s.title);
        String who = s.artist.isEmpty() ? a.getString(R.string.unknown_artist) : s.artist;
        if (!TextUtils.equals(under.getText(), who)) under.setText(who);
        cover.set(Covers.get(a).get(s, Ui.dp(a, 48), coverIn));
        if (p.playing != shownPlaying) {
            shownPlaying = p.playing;
            toggle.setImageDrawable(Ui.icon(a, p.playing ? R.drawable.ic_pause : R.drawable.ic_play, R.color.on_accent, 28));
            toggle.setContentDescription(a.getString(p.playing ? R.string.pause : R.string.play));
        }
        boolean book = p.book != null;
        next.setImageDrawable(Ui.icon(a, book ? R.drawable.ic_forward30 : R.drawable.ic_next, R.color.text, 28));
        next.setContentDescription(a.getString(book ? R.string.forward_30 : R.string.next));
    }
}
