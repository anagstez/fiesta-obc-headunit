package local.moto.player;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Every launchable app, in the launcher's look. */
public class AllAppsActivity extends Activity {
    private static class Item { String label; Drawable icon; Intent intent; }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        final Context c = this;
        PackageManager pm = getPackageManager();
        Intent q = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        final List<Item> items = new ArrayList<>();
        for (ResolveInfo ri : pm.queryIntentActivities(q, 0)) {
            if (ri.activityInfo.packageName.equals(getPackageName())) continue;
            Item it = new Item();
            it.label = String.valueOf(ri.loadLabel(pm));
            it.icon = ri.loadIcon(pm);
            it.intent = pm.getLaunchIntentForPackage(ri.activityInfo.packageName);
            if (it.intent != null) items.add(it);
        }
        Collections.sort(items, (x, y) -> x.label.compareToIgnoreCase(y.label));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new Ui.Glow());
        root.setPadding(Ui.dp(c, 22), Ui.dp(c, 8), Ui.dp(c, 22), Ui.dp(c, 10));

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout back = new FrameLayout(this);
        back.setBackground(Ui.circle(Ui.CHIP));
        back.addView(new IconView(this, IconView.BACK, Ui.TEXT), new FrameLayout.LayoutParams(-1, -1));
        Ui.press(back);
        back.setOnClickListener(v -> finish());
        head.addView(back, new LinearLayout.LayoutParams(Ui.dp(c, 40), Ui.dp(c, 40)));
        TextView t = Ui.text(this, 26, Ui.TEXT, "sans-serif-light");
        t.setText("Усі додатки");
        t.setPadding(Ui.dp(c, 14), 0, 0, 0);
        head.addView(t);
        root.addView(head, new LinearLayout.LayoutParams(-1, Ui.dp(c, 52)));

        GridView grid = new GridView(this);
        grid.setNumColumns(7);
        grid.setVerticalSpacing(Ui.dp(c, 6));
        grid.setSelector(new ColorDrawable(0));
        grid.setVerticalScrollBarEnabled(false);
        grid.setOverScrollMode(View.OVER_SCROLL_NEVER);
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                Item it = items.get(i);
                LinearLayout cell = new LinearLayout(c);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setPadding(0, Ui.dp(c, 8), 0, Ui.dp(c, 8));
                ImageView iv = new ImageView(c);
                iv.setImageDrawable(it.icon);
                cell.addView(iv, new LinearLayout.LayoutParams(Ui.dp(c, 52), Ui.dp(c, 52)));
                TextView l = Ui.text(c, 12, Ui.TEXT, "sans-serif");
                l.setGravity(Gravity.CENTER);
                l.setSingleLine(true);
                l.setText(it.label);
                l.setPadding(Ui.dp(c, 4), Ui.dp(c, 6), Ui.dp(c, 4), 0);
                cell.addView(l);
                Ui.press(cell);
                cell.setOnClickListener(x -> { try { startActivity(it.intent); } catch (Exception ignored) { } });
                return cell;
            }
        });
        root.addView(grid, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
    }
}
