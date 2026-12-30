package com.example.filemanager;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.format.DateFormat;
import android.text.format.Formatter;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<File> items = new ArrayList<>();
    private final Set<File> selected = new LinkedHashSet<>();
    private final List<File> clipboard = new ArrayList<>();
    private boolean moving, showHidden;
    private int sort; // 0 name, 1 newest, 2 largest
    private String query; // non-null while showing search results
    private int searchId;
    private File root, dir;
    private TextView path;
    private LinearLayout bar;
    private BaseAdapter adapter;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        root = dir = Environment.getExternalStorageDirectory();
        if (state != null) dir = new File(state.getString("dir", root.getPath()));

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setOnApplyWindowInsetsListener((v, in) -> {
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in;
        });

        path = new TextView(this);
        path.setPadding(dp(16), dp(12), dp(16), dp(8));
        path.setTextSize(16);
        page.addView(path);

        ListView list = new ListView(this);
        adapter = new BaseAdapter() {
            @Override public int getCount() { return items.size(); }
            @Override public Object getItem(int i) { return items.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View old, ViewGroup parent) {
                TextView t = old != null ? (TextView) old : new TextView(MainActivity.this);
                File f = items.get(i);
                String info = f.isDirectory() ? "Folder" : Formatter.formatFileSize(MainActivity.this, f.length());
                info += "  •  " + DateFormat.getMediumDateFormat(MainActivity.this).format(new Date(f.lastModified()));
                if (query != null) info += "\n" + f.getParent();
                String mark = selected.contains(f) ? "✅  " : f.isDirectory() ? "📁  " : "📄  ";
                t.setText(mark + f.getName() + "\n" + info);
                t.setTextSize(16);
                t.setPadding(dp(16), dp(12), dp(16), dp(12));
                t.setBackgroundColor(selected.contains(f) ? 0x332196F3 : 0);
                return t;
            }
        };
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, i, id) -> {
            File f = items.get(i);
            if (!selected.isEmpty()) toggle(f);
            else if (f.isDirectory()) go(f);
            else send(f, Intent.ACTION_VIEW);
        });
        list.setOnItemLongClickListener((p, v, i, id) -> { toggle(items.get(i)); return true; });
        page.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));

        bar = new LinearLayout(this);
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.addView(bar);
        page.addView(scroll);
        setContentView(page);
        askPermission();
    }

    @Override protected void onResume() { super.onResume(); if (query == null) refresh(); }
    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("dir", dir.getPath());
    }
    @Override protected void onDestroy() { searchId++; worker.shutdown(); super.onDestroy(); }

    @Override public void onBackPressed() {
        if (!selected.isEmpty()) { selected.clear(); update(); }
        else if (query != null) go(dir);
        else if (!volumes().contains(dir) && dir.getParentFile() != null) go(dir.getParentFile());
        else super.onBackPressed();
    }

    private boolean allowed() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED;
    }

    private void askPermission() {
        if (allowed()) return;
        if (Build.VERSION.SDK_INT < 30) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return;
        }
        new AlertDialog.Builder(this).setTitle("Storage access needed")
                .setMessage("To manage your files, turn on \"All files access\" for File Manager.")
                .setPositiveButton("Open settings", (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                Uri.parse("package:" + getPackageName())));
                    } catch (ActivityNotFoundException e) {
                        startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                    }
                }).setNegativeButton("Cancel", null).show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) { refresh(); }

    private void go(File folder) {
        searchId++;
        query = null;
        dir = folder;
        selected.clear();
        refresh();
    }

    private void refresh() {
        items.clear();
        File[] files = dir.listFiles();
        if (files != null)
            for (File f : files) if (showHidden || !f.getName().startsWith(".")) items.add(f);
        sortItems();
        selected.retainAll(items);
        update();
    }

    private void sortItems() {
        Comparator<File> by = (a, b) -> a.getName().compareToIgnoreCase(b.getName());
        if (sort == 1) by = (a, b) -> Long.compare(b.lastModified(), a.lastModified());
        if (sort == 2) by = (a, b) -> Long.compare(b.length(), a.length());
        Comparator<File> foldersFirst = (a, b) -> Boolean.compare(b.isDirectory(), a.isDirectory());
        items.sort(foldersFirst.thenComparing(by));
    }

    private void update() {
        String where = query != null ? "Search: " + query : dir.getPath();
        if (!allowed()) where += "\nNo storage access yet. Tap Allow.";
        else if (items.isEmpty()) where += query != null ? "\nNothing found yet" : "\nEmpty folder";
        path.setText(where);
        adapter.notifyDataSetChanged();
        bar.removeAllViews();
        if (!selected.isEmpty()) {
            button("Copy", () -> hold(false));
            button("Move", () -> hold(true));
            button("Delete", this::confirmDelete);
            if (selected.size() == 1) {
                File f = selected.iterator().next();
                button("Rename", () -> rename(f));
                button("Details", () -> details(f));
                if (f.isFile()) button("Share", () -> send(f, Intent.ACTION_SEND));
            }
            button("All", () -> { selected.addAll(items); update(); });
            button("Cancel", () -> { selected.clear(); update(); });
            return;
        }
        if (!allowed()) button("Allow", this::askPermission);
        if (query != null) { button("Close search", () -> go(dir)); return; }
        if (!clipboard.isEmpty()) {
            button("Paste here (" + clipboard.size() + ")", this::paste);
            button("Cancel paste", () -> { clipboard.clear(); update(); });
        }
        if (!volumes().contains(dir)) button("Up", () -> go(dir.getParentFile()));
        button("New folder", () -> create(true));
        button("New file", () -> create(false));
        button("Search", () -> ask("Search this folder", "", this::search));
        button("Sort: " + new String[]{"name", "date", "size"}[sort], () -> { sort = (sort + 1) % 3; refresh(); });
        button(showHidden ? "Hide hidden" : "Show hidden", () -> { showHidden = !showHidden; refresh(); });
        if (volumes().size() > 1) button("Storage", this::pickStorage);
    }

    private void button(String label, Runnable action) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> action.run());
        bar.addView(b);
    }

    private void toggle(File f) {
        if (!selected.remove(f)) selected.add(f);
        update();
    }

    private List<File> volumes() {
        List<File> out = new ArrayList<>();
        out.add(root);
        for (File f : getExternalFilesDirs(null)) {
            if (f == null) continue;
            int cut = f.getPath().indexOf("/Android/");
            if (cut > 0) {
                File v = new File(f.getPath().substring(0, cut));
                if (!out.contains(v)) out.add(v);
            }
        }
        return out;
    }

    private void pickStorage() {
        List<File> v = volumes();
        String[] names = new String[v.size()];
        for (int i = 0; i < names.length; i++) names[i] = i == 0 ? "Phone storage" : "SD card / USB: " + v.get(i).getName();
        new AlertDialog.Builder(this).setItems(names, (d, i) -> go(v.get(i))).show();
    }

    private interface TextAction { void run(String text); }

    private void ask(String title, String initial, TextAction action) {
        EditText input = new EditText(this);
        input.setSingleLine();
        input.setText(initial);
        new AlertDialog.Builder(this).setTitle(title).setView(input)
                .setPositiveButton("OK", (d, w) -> action.run(input.getText().toString().trim()))
                .setNegativeButton("Cancel", null).show();
    }

    private void create(boolean folder) {
        ask(folder ? "New folder" : "New file", "", name -> {
            if (!FileOps.validName(name)) { toast("Invalid name"); return; }
            File f = new File(dir, name);
            try {
                if (f.exists()) toast("That name already exists");
                else if (!(folder ? f.mkdir() : f.createNewFile())) toast("Could not create it");
            } catch (IOException e) { toast(e.getMessage()); }
            refresh();
        });
    }

    private void rename(File f) {
        ask("Rename", f.getName(), name -> {
            File to = new File(f.getParentFile(), name);
            if (!FileOps.validName(name)) toast("Invalid name");
            else if (name.equals(f.getName())) return;
            else if (to.exists() && !name.equalsIgnoreCase(f.getName())) toast("That name already exists");
            else if (!f.renameTo(to)) toast("Could not rename");
            go(dir);
        });
    }

    private void hold(boolean move) {
        clipboard.clear();
        clipboard.addAll(selected);
        moving = move;
        go(dir);
        toast("Open the destination folder, then tap Paste here");
    }

    private void paste() {
        List<File> sources = new ArrayList<>(clipboard);
        File target = dir;
        boolean move = moving;
        clipboard.clear();
        run(move ? "Moving…" : "Copying…", () -> {
            for (File f : sources) {
                if (move) FileOps.move(f, target); else FileOps.copy(f, target);
            }
        });
    }

    private void confirmDelete() {
        List<File> doomed = new ArrayList<>(selected);
        String what = doomed.size() == 1 ? "\"" + doomed.get(0).getName() + "\"" : doomed.size() + " items";
        new AlertDialog.Builder(this).setTitle("Delete " + what + "?")
                .setMessage("This can't be undone. Folders are deleted with everything inside.")
                .setPositiveButton("Delete", (d, w) -> run("Deleting…", () -> {
                    for (File f : doomed) FileOps.delete(f);
                }))
                .setNegativeButton("Cancel", null).show();
    }

    private interface Job { void run() throws IOException; }

    @SuppressWarnings("deprecation")
    private void run(String message, Job job) {
        ProgressDialog wait = ProgressDialog.show(this, null, message, true, false);
        worker.execute(() -> {
            String error = null;
            try { job.run(); }
            catch (Exception e) { error = e.getMessage() != null ? e.getMessage() : e.toString(); }
            String result = error;
            runOnUiThread(() -> {
                if (isDestroyed()) return;
                wait.dismiss();
                if (result != null) toast("Failed: " + result);
                go(dir);
            });
        });
    }

    private void search(String text) {
        if (text.isEmpty()) return;
        query = text;
        selected.clear();
        items.clear();
        update();
        int id = ++searchId;
        File start = dir;
        boolean hidden = showHidden;
        String needle = text.toLowerCase(Locale.ROOT);
        new Thread(() -> {
            List<File> found = new ArrayList<>();
            Deque<File> todo = new ArrayDeque<>();
            todo.add(start);
            while (!todo.isEmpty() && found.size() < 500 && id == searchId) {
                File[] files = todo.removeFirst().listFiles();
                if (files == null) continue;
                for (File f : files) {
                    if (!hidden && f.getName().startsWith(".")) continue;
                    if (f.getName().toLowerCase(Locale.ROOT).contains(needle)) found.add(f);
                    if (f.isDirectory() && !java.nio.file.Files.isSymbolicLink(f.toPath())) todo.add(f);
                }
            }
            runOnUiThread(() -> {
                if (id != searchId) return;
                items.clear();
                items.addAll(found);
                sortItems();
                update();
                toast("Found " + found.size());
            });
        }).start();
    }

    private void send(File f, String action) {
        Uri uri = OpenProvider.uriFor(f);
        Intent i = new Intent(action).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (action.equals(Intent.ACTION_SEND)) {
            i.setType(OpenProvider.mime(f)).putExtra(Intent.EXTRA_STREAM, uri);
            i.setClipData(android.content.ClipData.newRawUri(null, uri));
        } else i.setDataAndType(uri, OpenProvider.mime(f));
        try { startActivity(Intent.createChooser(i, f.getName())); }
        catch (ActivityNotFoundException e) { toast("No app can open this file"); }
    }

    private void details(File f) {
        String size = f.isDirectory() ? "Folder" : Formatter.formatFileSize(this, f.length());
        new AlertDialog.Builder(this).setTitle(f.getName())
                .setMessage("Path: " + f.getPath() + "\nSize: " + size + "\nModified: "
                        + java.text.DateFormat.getDateTimeInstance().format(new Date(f.lastModified())))
                .setPositiveButton("OK", null).show();
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }
}
