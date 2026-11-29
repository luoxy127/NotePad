/*
 * Copyright (C) 2007 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.example.android.notepad;

import com.example.android.notepad.NotePad;

import android.app.ListActivity;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.graphics.Paint;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.Log;
import android.view.ContextMenu;
import android.view.Menu;
import android.view.MenuInflater;
import android.view.MenuItem;
import android.view.View;
import android.view.ContextMenu.ContextMenuInfo;
import android.widget.AdapterView;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.SimpleCursorAdapter;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;


/**
 * Displays a list of notes. Will display notes from the {@link Uri}
 * provided in the incoming Intent if there is one, otherwise it defaults to displaying the
 * contents of the {@link NotePadProvider}.
 *
 * NOTE: Notice that the provider operations in this Activity are taking place on the UI thread.
 * This is not a good practice. It is only done here to make the code more readable. A real
 * application should use the {@link android.content.AsyncQueryHandler} or
 * {@link android.os.AsyncTask} object to perform operations asynchronously on a separate thread.
 */
public class NotesList extends ListActivity {

    // For logging and debugging
    private static final String TAG = "NotesList";

    /**
     * The columns needed by the cursor adapter
     */
    private static final String[] PROJECTION = new String[] {
            NotePad.Notes._ID, // 0
            NotePad.Notes.COLUMN_NAME_TITLE, // 1
            NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE, // 2
            NotePad.Notes.COLUMN_NAME_DONE, // 3
            NotePad.Notes.COLUMN_NAME_NOTE, // 4
    };

    /** The index of the title column */
    private static final int COLUMN_INDEX_TITLE = 1;

    /** The index of the modification (timestamp) column */
    private static final int COLUMN_INDEX_MODIFIED = 2;

    /** The index of the to-do flag column */
    private static final int COLUMN_INDEX_DONE = 3;

    /** The index of the note content column (used for the list summary) */
    private static final int COLUMN_INDEX_NOTE = 4;

    /** Request code for the system "create document" dialog used by export */
    private static final int REQUEST_EXPORT = 100;

    /** The note being exported, kept until the system file picker returns */
    private Uri mExportNoteUri;

    /** The proposed file name (without extension) for the pending export. */
    private String mExportFileName;

    /** Formats the raw long timestamp into a readable date/time string. */
    private final SimpleDateFormat mDateFormat =
            new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());

    /** The adapter backing the note list; re-queried when the search text changes. */
    private SimpleCursorAdapter mAdapter;

    /** The search box at the top of the list. */
    private EditText mSearchInput;

    /** Whether the list is in multi-select mode for batch deletion. */
    private boolean mSelectMode = false;

    /** The note IDs currently checked in multi-select mode. */
    private final Set<Long> mSelectedIds = new HashSet<Long>();

    /** Status filter: 0 = all, 1 = active (unfinished), 2 = done. */
    private int mFilterState = 0;

    /** The three filter tab views. */
    private TextView mFilterAll;
    private TextView mFilterActive;
    private TextView mFilterDone;

    /** Format of the pending export: "txt" or "md". */
    private String mExportFormat = "txt";

    /**
     * onCreate is called when Android starts this Activity from scratch.
     */
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // Sets up the layout that contains the search box and the note list.
        // It must be called before getListView(), otherwise ListActivity has no
        // ListView to look for.
        setContentView(R.layout.notes_list);

        // The user does not need to hold down the key to use menu shortcuts.
        setDefaultKeyMode(DEFAULT_KEYS_SHORTCUT);

        /* If no data is given in the Intent that started this Activity, then this Activity
         * was started when the intent filter matched a MAIN action. We should use the default
         * provider URI.
         */
        // Gets the intent that started this Activity.
        Intent intent = getIntent();

        // If there is no data associated with the Intent, sets the data to the default URI, which
        // accesses a list of notes.
        if (intent.getData() == null) {
            intent.setData(NotePad.Notes.CONTENT_URI);
        }

        /*
         * Sets the callback for context menu activation for the ListView. The listener is set
         * to be this Activity. The effect is that context menus are enabled for items in the
         * ListView, and the context menu is handled by a method in NotesList.
         */
        getListView().setOnCreateContextMenuListener(this);

        // The search box that filters the list by title or note content.
        mSearchInput = (EditText) findViewById(R.id.search_input);

        // Status filter tabs: all / active / done.
        mFilterAll = (TextView) findViewById(R.id.filter_all);
        mFilterActive = (TextView) findViewById(R.id.filter_active);
        mFilterDone = (TextView) findViewById(R.id.filter_done);
        View.OnClickListener filterListener = new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                int id = v.getId();
                if (id == R.id.filter_all) {
                    mFilterState = 0;
                } else if (id == R.id.filter_active) {
                    mFilterState = 1;
                } else {
                    mFilterState = 2;
                }
                updateFilterTabs();
                refreshList(mSearchInput.getText().toString());
            }
        };
        mFilterAll.setOnClickListener(filterListener);
        mFilterActive.setOnClickListener(filterListener);
        mFilterDone.setOnClickListener(filterListener);
        updateFilterTabs();

        /*
         * The following two arrays create a "map" between columns in the cursor and view IDs
         * for items in the ListView. Each element in the dataColumns array represents
         * a column name; each element in the viewID array represents the ID of a View.
         * The SimpleCursorAdapter maps them in ascending order to determine where each column
         * value will appear in the ListView.
         */

        // The cursor columns to display: the title, timestamp, to-do flag and content summary.
        String[] dataColumns = {
                NotePad.Notes.COLUMN_NAME_TITLE,
                NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
                NotePad.Notes.COLUMN_NAME_DONE,
                NotePad.Notes.COLUMN_NAME_NOTE
        };

        // The view IDs that will display the cursor columns: the title TextView,
        // the timestamp TextView, the CheckBox and the summary TextView.
        int[] viewIDs = { android.R.id.text1, android.R.id.text2, R.id.done_check, R.id.text3 };

        // Performs the first query: an empty keyword means "show every note".
        Cursor cursor = queryNotes("");

        // Creates the backing adapter for the ListView.
        mAdapter = new SimpleCursorAdapter(
                this,                             // The Context for the ListView
                R.layout.noteslist_item,          // Points to the XML for a list item
                cursor,                           // The cursor to get items from
                dataColumns,
                viewIDs
        ) {
            @Override
            public void bindView(View view, Context context, Cursor c) {
                super.bindView(view, context, c);

                long id = c.getLong(c.getColumnIndexOrThrow(NotePad.Notes._ID));
                boolean done = c.getInt(COLUMN_INDEX_DONE) != 0;

                // Finished notes are dimmed as a whole row; unfinished ones stay opaque.
                view.setAlpha(done ? 0.45f : 1.0f);

                // Highlight rows checked in multi-select mode.
                if (mSelectMode && mSelectedIds.contains(id)) {
                    view.setBackgroundColor(0x33888888);
                } else {
                    view.setBackgroundColor(0x00000000);
                }
            }
        };

        /*
         * The timestamp column holds a raw long (System.currentTimeMillis()).
         * Without a binder it would be shown as a meaningless number, so it is
         * formatted here instead.
         */
        mAdapter.setViewBinder(new SimpleCursorAdapter.ViewBinder() {
            @Override
            public boolean setViewValue(View view, final Cursor c, int columnIndex) {
                if (view.getId() == android.R.id.text2) {
                    long millis = c.getLong(columnIndex);
                    ((TextView) view).setText(mDateFormat.format(new Date(millis)));
                    return true;   // value handled here, skip the default mapping
                }

                // The to-do flag: show the stored state, write the new state on tap.
                if (view.getId() == R.id.done_check) {
                    final CheckBox cb = (CheckBox) view;
                    final long noteId = c.getLong(c.getColumnIndexOrThrow(NotePad.Notes._ID));
                    final View root = (View) cb.getParent();

                    cb.setChecked(c.getInt(columnIndex) != 0);
                    cb.setOnClickListener(new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            ContentValues values = new ContentValues();
                            values.put(NotePad.Notes.COLUMN_NAME_DONE, cb.isChecked() ? 1 : 0);
                            getContentResolver().update(
                                    ContentUris.withAppendedId(getIntent().getData(), noteId),
                                    values, null, null);

                            // Brief row highlight as tap feedback, then restore.
                            root.setBackgroundColor(0x33888888);
                            root.postDelayed(new Runnable() {
                                @Override
                                public void run() {
                                    root.setBackgroundColor(0x00000000);
                                }
                            }, 250);

                            // The list uses a plain cursor, so notifyChange() alone does not
                            // refresh it. Re-query so the title's strike-through keeps up.
                            cb.post(new Runnable() {
                                @Override
                                public void run() {
                                    refreshList(mSearchInput.getText().toString());
                                }
                            });
                        }
                    });
                    return true;
                }

                // Finished notes get a strike-through so their state is visible.
                if (view.getId() == android.R.id.text1) {
                    boolean done = c.getInt(c.getColumnIndexOrThrow(NotePad.Notes.COLUMN_NAME_DONE)) != 0;
                    TextView title = (TextView) view;
                    String rawTitle = c.getString(columnIndex);
                    String systemUntitled = getString(android.R.string.untitled);
                    boolean noTitle = TextUtils.isEmpty(rawTitle) || systemUntitled.equals(rawTitle);
                    title.setText(noTitle ? getString(R.string.untitled_title) : rawTitle);
                    title.setPaintFlags(done
                            ? (title.getPaintFlags() | Paint.STRIKE_THRU_TEXT_FLAG)
                            : (title.getPaintFlags() & ~Paint.STRIKE_THRU_TEXT_FLAG));
                    return true;
                }

                // The one-line content summary: first 20 characters of the note body.
                if (view.getId() == R.id.text3) {
                    ((TextView) view).setText(buildSummary(c.getString(COLUMN_INDEX_NOTE)));
                    return true;
                }

                return false;
            }
        });

        // Sets the ListView's adapter to be the cursor adapter that was just created.
        setListAdapter(mAdapter);

        /*
         * Re-queries as the user types, so the list narrows down to notes whose
         * title or content contains the typed keyword.
         */
        mSearchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                refreshList(s.toString());
            }
        });
    }

    /**
     * Turns the note body into a one-line summary: all whitespace runs become a
     * single space, and anything longer than 20 characters is truncated with an ellipsis.
     */
    private String buildSummary(String note) {
        if (TextUtils.isEmpty(note)) {
            return "";
        }
        String flat = note.replaceAll("\\s+", " ").trim();
        if (flat.length() > 20) {
            return flat.substring(0, 20) + "…";
        }
        return flat;
    }

    /**
     * Queries the notes provider. When keyword is non-empty, only notes whose title
     * or content contains the keyword are returned; otherwise every note is returned.
     */
    private Cursor queryNotes(String keyword) {
        List<String> clauses = new ArrayList<String>();
        List<String> args = new ArrayList<String>();

        if (!TextUtils.isEmpty(keyword)) {
            clauses.add("(" + NotePad.Notes.COLUMN_NAME_TITLE + " LIKE ? OR "
                    + NotePad.Notes.COLUMN_NAME_NOTE + " LIKE ?)");
            String pattern = "%" + keyword + "%";
            args.add(pattern);
            args.add(pattern);
        }

        // Status filter: 1 = unfinished, 2 = finished.
        if (mFilterState == 1) {
            clauses.add(NotePad.Notes.COLUMN_NAME_DONE + " = 0");
        } else if (mFilterState == 2) {
            clauses.add(NotePad.Notes.COLUMN_NAME_DONE + " = 1");
        }

        String selection = clauses.isEmpty() ? null : TextUtils.join(" AND ", clauses);
        String[] selectionArgs = args.toArray(new String[0]);

        return getContentResolver().query(
                getIntent().getData(),
                PROJECTION,
                selection,
                selectionArgs,
                NotePad.Notes.DEFAULT_SORT_ORDER
        );
    }

    /** Highlights the active filter tab and clears the others. */
    private void updateFilterTabs() {
        mFilterAll.setBackgroundColor(mFilterState == 0 ? 0x33888888 : 0x00000000);
        mFilterActive.setBackgroundColor(mFilterState == 1 ? 0x33888888 : 0x00000000);
        mFilterDone.setBackgroundColor(mFilterState == 2 ? 0x33888888 : 0x00000000);
    }

    /**
     * Re-runs the query with the given keyword and hands the new cursor to the
     * adapter. changeCursor() closes the previous cursor for us.
     */
    private void refreshList(String keyword) {
        if (mAdapter == null) {
            return;
        }
        mAdapter.changeCursor(queryNotes(keyword));
    }

    /** Enters multi-select mode for batch deletion. */
    private void enterSelectMode() {
        mSelectMode = true;
        mSelectedIds.clear();
        invalidateOptionsMenu();
        mAdapter.notifyDataSetChanged();
    }

    /** Leaves multi-select mode without deleting anything. */
    private void exitSelectMode() {
        mSelectMode = false;
        mSelectedIds.clear();
        invalidateOptionsMenu();
        if (mAdapter != null) {
            mAdapter.notifyDataSetChanged();
        }
    }

    /** Deletes every checked note, then leaves multi-select mode and refreshes the list. */
    private void deleteSelected() {
        for (Long id : mSelectedIds) {
            getContentResolver().delete(
                    ContentUris.withAppendedId(getIntent().getData(), id), null, null);
        }
        exitSelectMode();
        refreshList(mSearchInput.getText().toString());
    }

    /**
     * Notes added, edited or deleted in NoteEditor come back to this Activity
     * without it being recreated, so the list is re-queried here to stay current.
     */
    @Override
    protected void onResume() {
        super.onResume();
        if (mAdapter != null) {
            refreshList(mSearchInput.getText().toString());
        }
    }

    /**
     * Receives the destination chosen in the system file picker and writes the note
     * into it. The text stream comes straight from NotePadProvider's
     * openTypedAssetFile() implementation, which produces "title\n\nnote".
     */
    /** Columns read when composing an exported file. */
    private static final String[] EXPORT_PROJECTION = new String[] {
            NotePad.Notes.COLUMN_NAME_TITLE,
            NotePad.Notes.COLUMN_NAME_NOTE,
            NotePad.Notes.COLUMN_NAME_CREATE_DATE,
            NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE,
            NotePad.Notes.COLUMN_NAME_DONE
    };

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_EXPORT || resultCode != RESULT_OK
                || data == null || data.getData() == null || mExportNoteUri == null) {
            return;
        }

        Cursor exportCursor = null;
        OutputStream out = null;
        try {
            exportCursor = getContentResolver().query(
                    mExportNoteUri, EXPORT_PROJECTION, null, null, null);
            if (exportCursor == null || !exportCursor.moveToFirst()) {
                throw new IOException("笔记不存在或已被删除");
            }

            String content = buildExportContent(exportCursor, mExportFormat);
            out = getContentResolver().openOutputStream(data.getData());
            out.write(content.getBytes("UTF-8"));

            Toast.makeText(this,
                    getString(R.string.export_success, mExportFileName),
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Log.e(TAG, "export failed", e);
            String reason = e.getMessage() == null ? "未知错误" : e.getMessage();
            Toast.makeText(this,
                    getString(R.string.export_fail, reason),
                    Toast.LENGTH_LONG).show();
        } finally {
            if (exportCursor != null) {
                exportCursor.close();
            }
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                }
            }
        }
    }

    /**
     * Builds the exported text from the note row. The TXT format uses plain
     * lines; the Markdown format prefixes the title with "#" and lists the
     * metadata as bullet items.
     */
    private String buildExportContent(Cursor c, String format) {
        String title = c.getString(0);
        String note = c.getString(1);
        long created = c.getLong(2);
        long modified = c.getLong(3);
        boolean done = c.getInt(4) != 0;

        if (TextUtils.isEmpty(title)) {
            title = "untitled";
        }
        if (note == null) {
            note = "";
        }

        String state = getString(done ? R.string.state_done : R.string.state_active);
        String createdStr = mDateFormat.format(new Date(created));
        String modifiedStr = mDateFormat.format(new Date(modified));

        StringBuilder sb = new StringBuilder();
        if ("md".equals(format)) {
            sb.append("# ").append(title).append("\n\n");
            sb.append("- 状态：").append(state).append("\n");
            sb.append("- 创建：").append(createdStr).append("\n");
            sb.append("- 修改：").append(modifiedStr).append("\n\n");
            sb.append(note);
        } else {
            sb.append(title).append("\n\n");
            sb.append("状态：").append(state).append("\n");
            sb.append("创建：").append(createdStr).append("\n");
            sb.append("修改：").append(modifiedStr).append("\n\n");
            sb.append(note);
        }
        return sb.toString();
    }

    /**
     * Called when the user clicks the device's Menu button the first time for
     * this Activity. Android passes in a Menu object that is populated with items.
     *
     * Sets up a menu that provides the Insert option plus a list of alternative actions for
     * this Activity. Other applications that want to handle notes can "register" themselves in
     * Android by providing an intent filter that includes the category ALTERNATIVE and the
     * mimeTYpe NotePad.Notes.CONTENT_TYPE. If they do this, the code in onCreateOptionsMenu()
     * will add the Activity that contains the intent filter to its list of options. In effect,
     * the menu will offer the user other applications that can handle notes.
     * @param menu A Menu object, to which menu items should be added.
     * @return True, always. The menu should be displayed.
     */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        // Inflate menu from XML resource
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.list_options_menu, menu);

        // Generate any additional actions that can be performed on the
        // overall list.  In a normal install, there are no additional
        // actions found here, but this allows other applications to extend
        // our menu with their own actions.
        Intent intent = new Intent(null, getIntent().getData());
        intent.addCategory(Intent.CATEGORY_ALTERNATIVE);
        menu.addIntentOptions(Menu.CATEGORY_ALTERNATIVE, 0, 0,
                new ComponentName(this, NotesList.class), null, intent, 0, null);

        return super.onCreateOptionsMenu(menu);
    }

    @Override
    public boolean onPrepareOptionsMenu(Menu menu) {
        super.onPrepareOptionsMenu(menu);

        // Toggle menu items between normal and multi-select modes.
        MenuItem batchItem = menu.findItem(R.id.menu_batch_delete);
        MenuItem deleteSel = menu.findItem(R.id.menu_delete_selected);
        MenuItem cancelSel = menu.findItem(R.id.menu_cancel_select);
        batchItem.setVisible(!mSelectMode);
        deleteSel.setVisible(mSelectMode);
        cancelSel.setVisible(mSelectMode);
        menu.findItem(R.id.menu_add).setVisible(!mSelectMode);
        menu.findItem(R.id.menu_paste).setVisible(!mSelectMode);
        if (mSelectMode) {
            deleteSel.setTitle(getString(R.string.menu_delete_selected, mSelectedIds.size()));
            deleteSel.setEnabled(!mSelectedIds.isEmpty());
        }

        // The paste menu item is enabled if there is data on the clipboard.
        ClipboardManager clipboard = (ClipboardManager)
                getSystemService(Context.CLIPBOARD_SERVICE);


        MenuItem mPasteItem = menu.findItem(R.id.menu_paste);

        // If the clipboard contains an item, enables the Paste option on the menu.
        if (clipboard.hasPrimaryClip()) {
            mPasteItem.setEnabled(true);
        } else {
            // If the clipboard is empty, disables the menu's Paste option.
            mPasteItem.setEnabled(false);
        }

        // Gets the number of notes currently being displayed.
        final boolean haveItems = getListAdapter().getCount() > 0;

        // If there are any notes in the list (which implies that one of
        // them is selected), then we need to generate the actions that
        // can be performed on the current selection.  This will be a combination
        // of our own specific actions along with any extensions that can be
        // found.
        if (haveItems) {

            // This is the selected item.
            Uri uri = ContentUris.withAppendedId(getIntent().getData(), getSelectedItemId());

            // Creates an array of Intents with one element. This will be used to send an Intent
            // based on the selected menu item.
            Intent[] specifics = new Intent[1];

            // Sets the Intent in the array to be an EDIT action on the URI of the selected note.
            specifics[0] = new Intent(Intent.ACTION_EDIT, uri);

            // Creates an array of menu items with one element. This will contain the EDIT option.
            MenuItem[] items = new MenuItem[1];

            // Creates an Intent with no specific action, using the URI of the selected note.
            Intent intent = new Intent(null, uri);

            /* Adds the category ALTERNATIVE to the Intent, with the note ID URI as its
             * data. This prepares the Intent as a place to group alternative options in the
             * menu.
             */
            intent.addCategory(Intent.CATEGORY_ALTERNATIVE);

            /*
             * Add alternatives to the menu
             */
            menu.addIntentOptions(
                Menu.CATEGORY_ALTERNATIVE,  // Add the Intents as options in the alternatives group.
                Menu.NONE,                  // A unique item ID is not required.
                Menu.NONE,                  // The alternatives don't need to be in order.
                null,                       // The caller's name is not excluded from the group.
                specifics,                  // These specific options must appear first.
                intent,                     // These Intent objects map to the options in specifics.
                Menu.NONE,                  // No flags are required.
                items                       // The menu items generated from the specifics-to-
                                            // Intents mapping
            );
                // If the Edit menu item exists, adds shortcuts for it.
                if (items[0] != null) {

                    // Sets the Edit menu item shortcut to numeric "1", letter "e"
                    items[0].setShortcut('1', 'e');
                }
            } else {
                // If the list is empty, removes any existing alternative actions from the menu
                menu.removeGroup(Menu.CATEGORY_ALTERNATIVE);
            }

        // Displays the menu
        return true;
    }

    /**
     * This method is called when the user selects an option from the menu, but no item
     * in the list is selected. If the option was INSERT, then a new Intent is sent out with action
     * ACTION_INSERT. The data from the incoming Intent is put into the new Intent. In effect,
     * this triggers the NoteEditor activity in the NotePad application.
     *
     * If the item was not INSERT, then most likely it was an alternative option from another
     * application. The parent method is called to process the item.
     * @param item The menu item that was selected by the user
     * @return True, if the INSERT menu item was selected; otherwise, the result of calling
     * the parent method.
     */
    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == R.id.menu_add) {
            /*
             * Launches a new Activity using an Intent. The intent filter for the Activity
             * has to have action ACTION_INSERT. No category is set, so DEFAULT is assumed.
             * In effect, this starts the NoteEditor Activity in NotePad.
             */
            startActivity(new Intent(Intent.ACTION_INSERT, getIntent().getData()));
            return true;
        } else if (item.getItemId() == R.id.menu_paste) {
            /*
             * Launches a new Activity using an Intent. The intent filter for the Activity
             * has to have action ACTION_PASTE. No category is set, so DEFAULT is assumed.
             * In effect, this starts the NoteEditor Activity in NotePad.
             */
            startActivity(new Intent(Intent.ACTION_PASTE, getIntent().getData()));
            return true;
        } else if (item.getItemId() == R.id.menu_batch_delete) {
            enterSelectMode();
            return true;
        } else if (item.getItemId() == R.id.menu_cancel_select) {
            exitSelectMode();
            return true;
        } else if (item.getItemId() == R.id.menu_delete_selected) {
            deleteSelected();
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    /**
     * This method is called when the user context-clicks a note in the list. NotesList registers
     * itself as the handler for context menus in its ListView (this is done in onCreate()).
     *
     * The only available options are COPY and DELETE.
     *
     * Context-click is equivalent to long-press.
     *
     * @param menu A ContexMenu object to which items should be added.
     * @param view The View for which the context menu is being constructed.
     * @param menuInfo Data associated with view.
     * @throws ClassCastException
     */
    @Override
    public void onCreateContextMenu(ContextMenu menu, View view, ContextMenuInfo menuInfo) {

        // Long-press menu is suppressed while in multi-select mode.
        if (mSelectMode) {
            return;
        }

        // The data from the menu item.
        AdapterView.AdapterContextMenuInfo info;

        // Tries to get the position of the item in the ListView that was long-pressed.
        try {
            // Casts the incoming data object into the type for AdapterView objects.
            info = (AdapterView.AdapterContextMenuInfo) menuInfo;
        } catch (ClassCastException e) {
            // If the menu object can't be cast, logs an error.
            Log.e(TAG, "bad menuInfo", e);
            return;
        }

        /*
         * Gets the data associated with the item at the selected position. getItem() returns
         * whatever the backing adapter of the ListView has associated with the item. In NotesList,
         * the adapter associated all of the data for a note with its list item. As a result,
         * getItem() returns that data as a Cursor.
         */
        Cursor cursor = (Cursor) getListAdapter().getItem(info.position);

        // If the cursor is empty, then for some reason the adapter can't get the data from the
        // provider, so returns null to the caller.
        if (cursor == null) {
            // For some reason the requested item isn't available, do nothing
            return;
        }

        // Inflate menu from XML resource
        MenuInflater inflater = getMenuInflater();
        inflater.inflate(R.menu.list_context_menu, menu);

        // Sets the menu header to be the title of the selected note.
        menu.setHeaderTitle(cursor.getString(COLUMN_INDEX_TITLE));

        // Append to the
        // menu items for any other activities that can do stuff with it
        // as well.  This does a query on the system for any activities that
        // implement the ALTERNATIVE_ACTION for our data, adding a menu item
        // for each one that is found.
        Intent intent = new Intent(null, Uri.withAppendedPath(getIntent().getData(), 
                                        Integer.toString((int) info.id) ));
        intent.addCategory(Intent.CATEGORY_ALTERNATIVE);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        menu.addIntentOptions(Menu.CATEGORY_ALTERNATIVE, 0, 0,
                new ComponentName(this, NotesList.class), null, intent, 0, null);
    }

    /**
     * This method is called when the user selects an item from the context menu
     * (see onCreateContextMenu()). The only menu items that are actually handled are DELETE and
     * COPY. Anything else is an alternative option, for which default handling should be done.
     *
     * @param item The selected menu item
     * @return True if the menu item was DELETE, and no default processing is need, otherwise false,
     * which triggers the default handling of the item.
     * @throws ClassCastException
     */
    @Override
    public boolean onContextItemSelected(MenuItem item) {
        // The data from the menu item.
        AdapterView.AdapterContextMenuInfo info;

        /*
         * Gets the extra info from the menu item. When an note in the Notes list is long-pressed, a
         * context menu appears. The menu items for the menu automatically get the data
         * associated with the note that was long-pressed. The data comes from the provider that
         * backs the list.
         *
         * The note's data is passed to the context menu creation routine in a ContextMenuInfo
         * object.
         *
         * When one of the context menu items is clicked, the same data is passed, along with the
         * note ID, to onContextItemSelected() via the item parameter.
         */
        try {
            // Casts the data object in the item into the type for AdapterView objects.
            info = (AdapterView.AdapterContextMenuInfo) item.getMenuInfo();
        } catch (ClassCastException e) {

            // If the object can't be cast, logs an error
            Log.e(TAG, "bad menuInfo", e);

            // Triggers default processing of the menu item.
            return false;
        }
        // Appends the selected note's ID to the URI sent with the incoming Intent.
        Uri noteUri = ContentUris.withAppendedId(getIntent().getData(), info.id);

        /*
         * Gets the menu item's ID and compares it to known actions.
         */
        int id = item.getItemId();
        if (id == R.id.context_open) {
            // Launch activity to view/edit the currently selected item
            startActivity(new Intent(Intent.ACTION_EDIT, noteUri));
            return true;
        } else if (id == R.id.context_copy) { //BEGIN_INCLUDE(copy)
            // Gets a handle to the clipboard service.
            ClipboardManager clipboard = (ClipboardManager)
                    getSystemService(Context.CLIPBOARD_SERVICE);

            // Copies the notes URI to the clipboard. In effect, this copies the note itself
            clipboard.setPrimaryClip(ClipData.newUri(   // new clipboard item holding a URI
                    getContentResolver(),               // resolver to retrieve URI info
                    "Note",                             // label for the clip
                    noteUri));                          // the URI

            // Returns to the caller and skips further processing.
            return true;
            //END_INCLUDE(copy)
        } else if (id == R.id.context_delete) {
            // Deletes the note from the provider by passing in a URI in note ID format.
            // Please see the introductory note about performing provider operations on the
            // UI thread.
            getContentResolver().delete(
                    noteUri,  // The URI of the provider
                    null,     // No where clause is needed, since only a single note ID is being
                    // passed in.
                    null      // No where clause is used, so no where arguments are needed.
            );

            // Returns to the caller and skips further processing.
            return true;
        } else if (id == R.id.context_export_txt || id == R.id.context_export_md) {
            /*
             * Exports the selected note as a .txt or .md file. The system's
             * "create document" picker lets the user choose the destination,
             * which means no storage permission is needed at all.
             */
            mExportNoteUri = noteUri;
            mExportFormat = (id == R.id.context_export_md) ? "md" : "txt";

            Cursor cursor = (Cursor) getListAdapter().getItem(info.position);
            String title = cursor == null ? "" : cursor.getString(COLUMN_INDEX_TITLE);
            if (TextUtils.isEmpty(title)) {
                title = "untitled";
            }
            // Characters that are not allowed in a file name are replaced.
            String safeTitle = title.replaceAll("[/\\\\:*?\"<>|]", "_");
            String extension = mExportFormat.equals("md") ? ".md" : ".txt";
            mExportFileName = safeTitle + extension;

            Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            // Markdown uses its own MIME type so the system does not append
            // a ".txt" extension on top of the ".md" name.
            intent.setType(mExportFormat.equals("md") ? "text/markdown" : "text/plain");
            intent.putExtra(Intent.EXTRA_TITLE, mExportFileName);
            startActivityForResult(intent, REQUEST_EXPORT);
            return true;
        }
        return super.onContextItemSelected(item);
    }

    /**
     * This method is called when the user clicks a note in the displayed list.
     *
     * This method handles incoming actions of either PICK (get data from the provider) or
     * GET_CONTENT (get or create data). If the incoming action is EDIT, this method sends a
     * new Intent to start NoteEditor.
     * @param l The ListView that contains the clicked item
     * @param v The View of the individual item
     * @param position The position of v in the displayed list
     * @param id The row ID of the clicked item
     */
    @Override
    protected void onListItemClick(ListView l, View v, int position, long id) {

        // In multi-select mode, a row tap checks/unchecks it instead of opening it.
        if (mSelectMode) {
            if (mSelectedIds.contains(id)) {
                mSelectedIds.remove(id);
            } else {
                mSelectedIds.add(id);
            }
            mAdapter.notifyDataSetChanged();
            invalidateOptionsMenu();
            return;
        }

        // Constructs a new URI from the incoming URI and the row ID
        Uri uri = ContentUris.withAppendedId(getIntent().getData(), id);

        // Gets the action from the incoming Intent
        String action = getIntent().getAction();

        // Handles requests for note data
        if (Intent.ACTION_PICK.equals(action) || Intent.ACTION_GET_CONTENT.equals(action)) {

            // Sets the result to return to the component that called this Activity. The
            // result contains the new URI
            setResult(RESULT_OK, new Intent().setData(uri));
        } else {

            // Sends out an Intent to start an Activity that can handle ACTION_EDIT. The
            // Intent's data is the note ID URI. The effect is to call NoteEdit.
            startActivity(new Intent(Intent.ACTION_EDIT, uri));
        }
    }
}
