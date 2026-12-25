package com.firesahc.xposed.godmodepro.runtime.window;

import android.graphics.BitmapFactory;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.text.Spanned;
import android.text.SpannedString;
import android.util.Base64;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger;
import com.firesahc.xposed.godmodepro.runtime.execution.PropertyLedger.Key;

final class ViewProperties implements PropertyLedger.Access<View> {
    @Override public Object read(View v, Key key) {
        return switch (key) {
            case WIDTH -> v.getLayoutParams().width;
            case HEIGHT -> v.getLayoutParams().height;
            case X -> ((ViewGroup.MarginLayoutParams) v.getLayoutParams()).leftMargin;
            case Y -> ((ViewGroup.MarginLayoutParams) v.getLayoutParams()).topMargin;
            case ALPHA -> v.getAlpha();
            case CLICKABLE -> v.isClickable();
            case TEXT -> {
                CharSequence text = ((TextView) v).getText();
                yield text instanceof Spanned ? SpannedString.valueOf(text) : text.toString();
            }
            case SIZE -> ((TextView) v).getTextSize();
            case IMAGE -> ((ImageView) v).getDrawable();
        };
    }

    @Override public Object resolve(View v, Key key, Object baseline, Object request) {
        return switch (key) {
            case TEXT -> {
                TextView label = (TextView) v;
                if (label.getFilters().length != 0 || label.onCheckIsTextEditor()
                        || label.getText() instanceof android.text.Editable)
                    throw new IllegalArgumentException("Host controls text");
                yield request;
            }
            case X, Y -> Math.addExact((int) baseline, (int) request);
            case SIZE -> {
                if (((TextView) v).getAutoSizeTextType() != TextView.AUTO_SIZE_TEXT_TYPE_NONE)
                    throw new IllegalArgumentException("Host controls text size");
                yield TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, (float) request,
                        v.getResources().getDisplayMetrics());
            }
            case IMAGE -> {
                byte[] png = Base64.decode((String) request, Base64.NO_WRAP);
                var bitmap = BitmapFactory.decodeByteArray(png, 0, png.length);
                if (bitmap == null) throw new IllegalArgumentException("Invalid image");
                yield new BitmapDrawable(v.getResources(), bitmap);
            }
            default -> request;
        };
    }

    @Override public void write(View v, Key key, Object value) {
        switch (key) {
            case WIDTH, HEIGHT, X, Y -> {
                var params = v.getLayoutParams();
                int number = (int) value;
                switch (key) {
                    case WIDTH -> params.width = number;
                    case HEIGHT -> params.height = number;
                    case X -> ((ViewGroup.MarginLayoutParams) params).leftMargin = number;
                    case Y -> ((ViewGroup.MarginLayoutParams) params).topMargin = number;
                }
                v.setLayoutParams(params);
            }
            case ALPHA -> v.setAlpha((float) value);
            case CLICKABLE -> v.setClickable((boolean) value);
            case TEXT -> ((TextView) v).setText((CharSequence) value);
            case SIZE -> ((TextView) v).setTextSize(TypedValue.COMPLEX_UNIT_PX, (float) value);
            case IMAGE -> ((ImageView) v).setImageDrawable((Drawable) value);
        }
    }
}
