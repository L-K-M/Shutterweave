package ch.lkmc.shutterweave;

import android.graphics.Insets;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

final class SystemInsets {
    private SystemInsets() {}

    static void pad(View content) {
        if (Build.VERSION.SDK_INT < 30) return;
        int left=content.getPaddingLeft(), top=content.getPaddingTop();
        int right=content.getPaddingRight(), bottom=content.getPaddingBottom();
        content.setOnApplyWindowInsetsListener((view,insets) -> {
            Insets safe=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            view.setPadding(left+safe.left,top+safe.top,right+safe.right,bottom+safe.bottom);
            return insets;
        });
    }
}
