package com.firesahc.xposed.godmodepro.testtarget;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.CheckBox;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** Independent binding and draw observations. No module imports, tags or rule inspection. */
public final class ListLabActivity extends Activity {
    private static final String TAG = "ListLab";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Card> attached = new ArrayList<>();
    private final ViewTreeObserver.OnDrawListener draws = this::observeDraw;
    private int nextBinding;
    private int frame;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setDecorFitsSystemWindows(false);
        setContentView(R.layout.list_lab);
        findViewById(R.id.dashboard).setOnApplyWindowInsetsListener((v, insets) -> {
            var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
        RecyclerView primary = findViewById(R.id.primary_feed);
        RecyclerView control = findViewById(R.id.control_feed);
        Feed feed = new Feed("primary", primary, false);
        new Feed("control", control, false);
        findViewById(R.id.swap_item).setOnClickListener(v -> feed.swap());
        findViewById(R.id.delay_swap).setOnClickListener(v -> {
            v.setEnabled(false);
            handler.postDelayed(() -> {
                feed.swap();
                v.setEnabled(true);
            }, 10_000);
        });
        findViewById(R.id.add_item).setOnClickListener(v -> feed.toggleInsertion());
        findViewById(R.id.refresh_feed).setOnClickListener(v -> feed.notifyItemRangeChanged(0, feed.getItemCount()));
        findViewById(R.id.jump_feed).setOnClickListener(v -> {
            v.setEnabled(false);
            primary.scrollToPosition(feed.getItemCount() - 1);
            handler.postDelayed(() -> {
                primary.scrollToPosition(0);
                v.setEnabled(true);
            }, 600);
        });
        this.<CheckBox>findViewById(R.id.same_id).setOnCheckedChangeListener((button, checked) -> {
            control.setId(checked ? R.id.primary_feed : R.id.control_feed);
            control.requestLayout();
        });
        findViewById(R.id.host_hide).setOnClickListener(v -> writeFirst(primary, View.GONE));
        findViewById(R.id.host_invisible).setOnClickListener(v -> writeFirst(primary, View.INVISIBLE));
        findViewById(R.id.host_show).setOnClickListener(v -> writeFirst(primary, View.VISIBLE));
        getWindow().getDecorView().getViewTreeObserver().addOnDrawListener(draws);
    }

    private void writeFirst(RecyclerView list, int visibility) {
        Card first = (Card) list.findViewHolderForAdapterPosition(0);
        if (first == null) return;
        first.hostVisibility = visibility;
        first.itemView.setVisibility(visibility);
        Log.i(TAG, "host binding=" + first.binding + " visibility=" + visibility);
    }

    private void observeDraw() {
        frame++;
        long now = System.nanoTime();
        for (Card card : attached) card.observe(frame, now);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        getWindow().getDecorView().getViewTreeObserver().removeOnDrawListener(draws);
        super.onDestroy();
    }

    private final class Feed extends RecyclerView.Adapter<Card> {
        private final String name;
        private final boolean nested;
        private boolean inserted;
        private boolean ordinary;

        Feed(String name, RecyclerView list, boolean nested) {
            this.name = name;
            this.nested = nested;
            list.setLayoutManager(new LinearLayoutManager(ListLabActivity.this,
                    nested ? RecyclerView.HORIZONTAL : RecyclerView.VERTICAL, false));
            list.setItemAnimator(null);
            list.setItemViewCacheSize(0);
            list.setAdapter(this);
        }

        void swap() {
            ordinary = !ordinary;
            notifyItemChanged(inserted ? 1 : 0);
        }

        void toggleInsertion() {
            inserted = !inserted;
            if (inserted) notifyItemInserted(0);
            else notifyItemRemoved(0);
        }

        @Override public int getItemCount() { return inserted ? 81 : 80; }

        @Override public int getItemViewType(int position) {
            int row = position - (inserted ? 1 : 0);
            if (!nested && row == 4) return 2;
            return row == 1 ? 1 : 0;
        }

        @Override public Card onCreateViewHolder(ViewGroup parent, int type) {
            if (type == 2) {
                RecyclerView inner = (RecyclerView) getLayoutInflater().inflate(R.layout.nested_feed, parent, false);
                new Feed(name + "/nested", inner, true);
                return new Card(inner);
            }
            View view = getLayoutInflater().inflate(R.layout.list_card, parent, false);
            if (nested) view.getLayoutParams().width = ViewGroup.LayoutParams.WRAP_CONTENT;
            return new Card(view);
        }

        @Override public void onBindViewHolder(Card card, int position) {
            int row = position - (inserted ? 1 : 0);
            boolean ad = row == 0 ? !ordinary : row == 1 || row == 2 || (row > 4 && row % 3 == 0);
            int count = row == 2 ? 2 : 1;
            if (card.badges != null) {
                card.title.setText(getString(R.string.card_title, row + 1));
                while (card.badges.getChildCount() < count) {
                    getLayoutInflater().inflate(R.layout.list_badge, card.badges, true);
                }
                while (card.badges.getChildCount() > count) card.badges.removeViewAt(count);
                for (int i = 0; i < count; i++) {
                    TextView badge = (TextView) card.badges.getChildAt(i);
                    badge.setText(ad ? R.string.ad_tag : R.string.normal_tag);
                    badge.setContentDescription(getString(ad ? R.string.ad_description : R.string.normal_description));
                }
            }
            // Only undo writes the host made itself. An unconditional VISIBLE would mask stale effects.
            if (card.hostVisibility != View.VISIBLE) {
                card.itemView.setVisibility(View.VISIBLE);
                card.hostVisibility = View.VISIBLE;
            }
            card.binding = ++nextBinding;
            card.firstFrame = 0;
            card.boundAt = System.nanoTime();
            Log.i(TAG, "bind list=" + name + " holder=" + System.identityHashCode(card) + " binding=" + card.binding
                    + " row=" + row + " type=" + card.getItemViewType() + " adLabels=" + (ad ? count : 0));
        }

        @Override public void onViewAttachedToWindow(Card card) {
            attached.add(card);
            card.firstFrame = 0;
        }

        @Override public void onViewDetachedFromWindow(Card card) {
            attached.remove(card);
            Log.i(TAG, "detach binding=" + card.binding);
        }
    }

    static final class Card extends RecyclerView.ViewHolder {
        final TextView title;
        final ViewGroup badges;
        int hostVisibility = View.VISIBLE;
        int binding;
        long boundAt;
        int firstFrame;
        int firstVisibility;
        int firstBadgeMask;
        private int lastVisibility;
        private int lastMask;

        Card(View view) {
            super(view);
            title = view.findViewById(R.id.card_title);
            badges = view.findViewById(R.id.badges);
        }

        void observe(int frame, long now) {
            int visibility = itemView.getVisibility();
            int mask = 0;
            if (badges != null) {
                for (int i = 0; i < badges.getChildCount(); i++) {
                    if (badges.getChildAt(i).isShown()) mask |= 1 << i;
                }
            }
            boolean first = firstFrame == 0;
            if (first) {
                firstFrame = frame;
                firstVisibility = visibility;
                firstBadgeMask = mask;
            }
            if (first || lastVisibility != visibility || lastMask != mask) {
                Log.i(TAG, "draw binding=" + binding + " frame=" + frame + " first=" + first
                        + " sinceBindNs=" + (now - boundAt) + " root=" + visibility + " shownBadgeMask=" + mask);
                lastVisibility = visibility;
                lastMask = mask;
            }
        }
    }
}
