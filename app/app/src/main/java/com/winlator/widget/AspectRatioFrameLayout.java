package com.winlator.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.util.AttributeSet;
import android.widget.FrameLayout;

import com.winlator.R;

public class AspectRatioFrameLayout extends FrameLayout {
    private float aspectRatio;

    public AspectRatioFrameLayout(Context context) {
        this(context, null);
    }

    public AspectRatioFrameLayout(Context context, AttributeSet attrs) {
        super(context, attrs);

        float ratio = 0;
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.AspectRatioFrameLayout);
            ratio = a.getFloat(R.styleable.AspectRatioFrameLayout_aspectRatio, 0);
            a.recycle();
        }
        this.aspectRatio = ratio;
    }

    public void setAspectRatio(float aspectRatio) {
        if (Math.abs(this.aspectRatio - aspectRatio) < 0.0001f) return;
        this.aspectRatio = aspectRatio;
        requestLayout();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        if (aspectRatio <= 0) {
            super.onMeasure(widthMeasureSpec, heightMeasureSpec);
            return;
        }

        int width = MeasureSpec.getSize(widthMeasureSpec);
        int height = Math.round(width / aspectRatio);
        super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY));
    }
}
