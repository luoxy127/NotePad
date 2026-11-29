# NotePad 记事本 —— Android 实验报告

## 一、项目概述

### 1.1 工程基本信息

| 项 | 内容 |
|---|---|
| 包名 | `com.example.android.notepad` |
| 开发语言 | Java |
| 数据存储 | SQLite（经 `ContentProvider` 封装访问） |
| 界面框架 | `ListActivity` + `SimpleCursorAdapter`，Holo 主题，未引入 AndroidX |
| compileSdk / minSdk / targetSdk | 23 / 11 / 23 |
| AGP / Gradle | 8.12.2 / 8.13 |
| 数据库文件 | `note_pad.db`，当前版本 `DATABASE_VERSION = 3` |

### 1.2 数据表结构

笔记表 `notes`，列定义见 `NotePad.java`：

| 列名 | 常量 | 类型 | 说明 |
|---|---|---|---|
| `_id` | `_ID` | INTEGER PRIMARY KEY | 笔记主键 |
| `title` | `COLUMN_NAME_TITLE` | TEXT | 笔记标题 |
| `note` | `COLUMN_NAME_NOTE` | TEXT | 笔记正文 |
| `created` | `COLUMN_NAME_CREATE_DATE` | INTEGER | 创建时间（毫秒时间戳） |
| `modified` | `COLUMN_NAME_MODIFICATION_DATE` | INTEGER | 最后修改时间（毫秒时间戳） |
| `done` | `COLUMN_NAME_DONE` | INTEGER | 待办状态：0 = 未完成，1 = 已完成 |

默认排序：`modified DESC`（按修改时间倒序）。

### 1.3 功能总览

- **基础功能**：列表项时间戳显示、按标题或内容查询。
- **拓展功能**：
  - 待办：勾选完成与删除线、整行弱化、状态筛选标签、编辑页完成开关、数据库增量迁移；
  - 导出：TXT / Markdown 双格式、元信息补全、SAF 系统文件选择器落盘、结果反馈；
  - UI 美化：列表摘要与标题兜底、搜索框圆角样式与黑色文字、编辑页独立标题行、批量多选删除。

---

## 二、基础功能

### 2.1 列表项时间戳显示

#### 功能描述

数据库 `modified` 列保存的是 `System.currentTimeMillis()` 得到的 **long 型毫秒数**，直接显示是一串无意义的数字。本功能通过 `SimpleCursorAdapter.ViewBinder` 接管时间戳列的绑定，将毫秒数格式化为 `yyyy-MM-dd HH:mm` 的可读日期时间，并与标题显示在同一行、靠右排列。

#### 运行截图

![列表时间戳显示](docs/screenshots/列表摘要界面.png)

#### 核心代码

时间格式化工具（`NotesList.java`）：

```java
/** Formats the raw long timestamp into a readable date/time string. */
private final SimpleDateFormat mDateFormat =
        new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault());
```

在 `ViewBinder` 中接管时间戳列（`android.R.id.text2`）：

```java
mAdapter.setViewBinder(new SimpleCursorAdapter.ViewBinder() {
    @Override
    public boolean setViewValue(View view, final Cursor c, int columnIndex) {
        if (view.getId() == android.R.id.text2) {
            long millis = c.getLong(columnIndex);
            ((TextView) view).setText(mDateFormat.format(new Date(millis)));
            return true;   // value handled here, skip the default mapping
        }
        // ...其余列的绑定
    }
});
```

列表项布局（`res/layout/noteslist_item.xml`）：标题与时间戳放在同一水平行内，标题占满剩余空间，时间戳靠右。

```xml
<LinearLayout
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:orientation="horizontal"
    android:gravity="center_vertical">

    <TextView
        android:id="@android:id/text1"
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_weight="1"
        android:textSize="16sp"
        android:singleLine="true"
        android:ellipsize="end" />

    <TextView
        android:id="@android:id/text2"
        android:layout_width="wrap_content"
        android:layout_height="wrap_content"
        android:layout_gravity="right"
        android:textSize="12sp"
        android:singleLine="true"
        android:paddingLeft="8dip" />
</LinearLayout>
```

---

### 2.2 按标题或内容查询

#### 功能描述

列表顶部提供搜索框，输入关键字时通过 `TextWatcher` 监听文本变化，实时重新查询数据库。查询条件同时匹配 **标题** 和 **正文**：只要标题或正文包含关键字即命中，使用 SQL `LIKE` 模糊匹配；关键字为空时返回全部笔记。查询条件与参数分离，使用占位符 `?` 传入，避免 SQL 拼接问题。

#### 运行截图

![按标题或内容查询](docs/screenshots/列表摘要界面.png)
![按标题或内容查询](docs/screenshots/按标题或内容查询1.png)
![按标题或内容查询](docs/screenshots/按标题或内容查询2.png)

#### 核心代码

搜索框文本监听（`NotesList.java`）：

```java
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
```

查询条件拼接（`NotesList.java`）：

```java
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

    // 待办状态筛选条件在此叠加（见 3.1.2 节）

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
```

查询后通过 `changeCursor()` 替换适配器中的旧游标，完成列表刷新：

```java
private void refreshList(String keyword) {
    if (mAdapter == null) {
        return;
    }
    mAdapter.changeCursor(queryNotes(keyword));
}
```

---

## 三、拓展功能

### 3.1 待办功能

#### 3.1.1 勾选完成、删除线与整行弱化

##### 功能描述

每条笔记左侧带一个勾选框，点击后将 `done` 状态写入数据库。标记为已完成的笔记：标题加删除线、整行透明度降低（`alpha = 0.45`）做弱化处理；未完成笔记保持不透明。勾选瞬间整行背景短暂高亮（250ms）作为点击反馈，随后恢复。勾选框设置 `focusable=false`，避免抢占整行的点击事件。

##### 运行截图

![勾选完成与删除线](docs/screenshots/列表摘要界面.png)

##### 核心代码

勾选状态写库与点击反馈（`NotesList.java` 的 `ViewBinder`）：

```java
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

            // 重新查询列表，使删除线等状态同步刷新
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
```

整行弱化与多选高亮（`NotesList.java` 的 `bindView()`）：

```java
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
```

---

#### 3.1.2 全部 / 未完成 / 已完成状态筛选

##### 功能描述

搜索框下方提供「全部 / 未完成 / 已完成」三个筛选标签，点击后按 `done` 状态过滤列表，当前选中标签高亮显示。筛选条件与关键字查询条件叠加生效。

##### 运行截图

![待办状态筛选标签](docs/screenshots/列表摘要界面.png)
![待办状态筛选标签](docs/screenshots/未完成.png)
![待办状态筛选标签](docs/screenshots/已完成.png)

##### 核心代码

标签点击监听（`NotesList.java`）：

```java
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
```

选中标签高亮（`NotesList.java`）：

```java
private void updateFilterTabs() {
    mFilterAll.setBackgroundColor(mFilterState == 0 ? 0x33888888 : 0x00000000);
    mFilterActive.setBackgroundColor(mFilterState == 1 ? 0x33888888 : 0x00000000);
    mFilterDone.setBackgroundColor(mFilterState == 2 ? 0x33888888 : 0x00000000);
}
```

状态过滤条件叠加到查询（`NotesList.java` 的 `queryNotes()`）：

```java
// Status filter: 1 = unfinished, 2 = finished.
if (mFilterState == 1) {
    clauses.add(NotePad.Notes.COLUMN_NAME_DONE + " = 0");
} else if (mFilterState == 2) {
    clauses.add(NotePad.Notes.COLUMN_NAME_DONE + " = 1");
}
```

---

#### 3.1.3 编辑页标记完成 / 取消完成

##### 功能描述

编辑页菜单提供「标记完成 / 取消完成」双向开关：打开已有笔记时根据当前 `done` 状态显示对应文案；点击后翻转状态写回数据库，并刷新菜单文案。新建中的笔记不显示该开关。

##### 运行截图

![编辑页待办开关](docs/screenshots/标记完成.png)
![编辑页待办开关](docs/screenshots/取消完成.png)

##### 核心代码

菜单可见性与文案（`NoteEditor.java` 的 `onPrepareOptionsMenu()`）：

```java
// The to-do toggle only applies to an existing note.
MenuItem toggleDone = menu.findItem(R.id.menu_toggle_done);
if (mState == STATE_INSERT) {
    toggleDone.setVisible(false);
} else {
    toggleDone.setVisible(true);
    toggleDone.setTitle(mDone == 1
            ? R.string.menu_toggle_done_undo
            : R.string.menu_toggle_done);
}
```

翻转状态写库（`NoteEditor.java` 的 `onOptionsItemSelected()`）：

```java
} else if (id == R.id.menu_toggle_done) {
    mDone = (mDone == 1) ? 0 : 1;
    ContentValues values = new ContentValues();
    values.put(NotePad.Notes.COLUMN_NAME_DONE, mDone);
    getContentResolver().update(mUri, values, null, null);
    invalidateOptionsMenu();
}
```

---

#### 3.1.4 数据库增量迁移（不丢原有数据）

##### 功能描述

待办状态需要新增 `done` 列。数据库版本由 2 升到 3：对 v2 及以上的旧库使用 `ALTER TABLE ADD COLUMN` 原地追加 `done` 列，默认值 `0`（未完成），原有笔记数据全部保留；仅 v1 旧库因表结构不兼容才整表重建。

##### 核心代码

`NotePadProvider.java` 的 `onUpgrade()`：

```java
@Override
public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
    Log.w(TAG, "Upgrading database from version " + oldVersion + " to " + newVersion);

    if (oldVersion < 2) {
        // v1 表结构与当前不兼容，整表重建（唯一会清数据的分支）
        db.execSQL("DROP TABLE IF EXISTS " + NotePad.Notes.TABLE_NAME);
        onCreate(db);
        return;
    }

    if (oldVersion < 3) {
        // v2 -> v3：追加待办标记列，保留全部已有笔记
        db.execSQL("ALTER TABLE " + NotePad.Notes.TABLE_NAME
                + " ADD COLUMN " + NotePad.Notes.COLUMN_NAME_DONE + " INTEGER DEFAULT 0");
    }
}
```

新建表语句同样包含 `done` 列（`onCreate()`）：

```java
db.execSQL("CREATE TABLE " + NotePad.Notes.TABLE_NAME + " ("
        + NotePad.Notes._ID + " INTEGER PRIMARY KEY,"
        + NotePad.Notes.COLUMN_NAME_TITLE + " TEXT,"
        + NotePad.Notes.COLUMN_NAME_NOTE + " TEXT,"
        + NotePad.Notes.COLUMN_NAME_CREATE_DATE + " INTEGER,"
        + NotePad.Notes.COLUMN_NAME_MODIFICATION_DATE + " INTEGER,"
        + NotePad.Notes.COLUMN_NAME_DONE + " INTEGER DEFAULT 0"
        + ");");
```

---

### 3.2 导出功能

#### 3.2.1 TXT / Markdown 双格式导出

##### 功能描述

长按笔记弹出的上下文菜单中，导出拆分为「导出 TXT」和「导出 Markdown」两项。导出使用系统 SAF（`ACTION_CREATE_DOCUMENT`）文件选择器，由用户选择保存目录，**无需声明存储权限**。文件名默认取笔记标题（非法文件名字符替换为 `_`），并按格式追加扩展名。两种格式使用不同 MIME 类型：Markdown 使用 `text/markdown`，避免系统在 `.md` 文件名后重复补 `.txt` 后缀。

##### 运行截图

![导出格式选择与系统保存器](docs/screenshots/导出1.png)
![导出格式选择与系统保存器](docs/screenshots/导出2.png)
![导出格式选择与系统保存器](docs/screenshots/导出3.png)

##### 核心代码

拉起系统保存选择器（`NotesList.java` 的 `onContextItemSelected()`）：

```java
} else if (id == R.id.context_export_txt || id == R.id.context_export_md) {
    mExportNoteUri = noteUri;
    mExportFormat = (id == R.id.context_export_md) ? "md" : "txt";

    Cursor cursor = (Cursor) getListAdapter().getItem(info.position);
    String title = cursor == null ? "" : cursor.getString(COLUMN_INDEX_TITLE);
    if (TextUtils.isEmpty(title)) {
        title = "untitled";
    }
    // 文件名中的非法字符替换为下划线
    String safeTitle = title.replaceAll("[/\\\\:*?\"<>|]", "_");
    String extension = mExportFormat.equals("md") ? ".md" : ".txt";
    mExportFileName = safeTitle + extension;

    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
    intent.addCategory(Intent.CATEGORY_OPENABLE);
    // Markdown 使用独立 MIME，避免系统重复追加 .txt 后缀
    intent.setType(mExportFormat.equals("md") ? "text/markdown" : "text/plain");
    intent.putExtra(Intent.EXTRA_TITLE, mExportFileName);
    startActivityForResult(intent, REQUEST_EXPORT);
    return true;
}
```

---

#### 3.2.2 导出内容补全元信息与结果反馈

##### 功能描述

导出文件不仅包含正文，还补全 **待办状态、创建时间、修改时间** 等元信息：TXT 用纯文本行展示，Markdown 用 `# 标题` 加项目符号列表展示。文件选择器返回后，查询笔记数据拼装内容，通过 `OutputStream` 以 UTF-8 写入目标文件；成功弹出带文件名的提示，失败则按异常信息提示原因。

##### 运行截图

![导出文件内容](docs/screenshots/待办筛选与导出界面.png)

##### 核心代码

导出内容拼装（`NotesList.java`）：

```java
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
```

写入目标文件与结果反馈（`NotesList.java` 的 `onActivityResult()`）：

```java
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
```

---

### 3.3 UI 美化

#### 3.3.1 列表项正文摘要与标题兜底

##### 功能描述

每条笔记在标题下方新增一行 **正文摘要**：将正文中的连续空白折叠为单个空格，截取前 20 个字符，超出部分以省略号 `…` 结尾。

标题兜底分保存与显示两层。保存环节，新建笔记时若标题留空，会自动取正文前 30 个字作为标题（见 3.3.3），因此正常新建流程产生的笔记一定带有标题，标题栏不会出现空白；显示环节，若某条记录的标题为空、或等于系统默认的 `Untitled`，列表兜底显示「无标题」。后者覆盖两类情况：旧版本遗留的记录，以及在编辑页手动把标题清空后保存的记录。

##### 运行截图

![列表摘要显示](docs/screenshots/列表摘要界面.png)

##### 核心代码

摘要生成（`NotesList.java`）：

```java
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
```

标题显示兜底与摘要绑定（`NotesList.java` 的 `ViewBinder`）：

```java
// 完成项标题加删除线；空标题兜底为“无标题”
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

// 正文摘要：前 20 字
if (view.getId() == R.id.text3) {
    ((TextView) view).setText(buildSummary(c.getString(COLUMN_INDEX_NOTE)));
    return true;
}
```

列表项新增摘要行（`res/layout/noteslist_item.xml`，`id` 为 `text3`）：

```xml
<TextView
    android:id="@+id/text3"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:textSize="13sp"
    android:textColor="?android:attr/textColorSecondary"
    android:singleLine="true"
    android:ellipsize="end" />
```

---

#### 3.3.2 搜索框圆角背景与放大镜图标

##### 功能描述

搜索框去掉 `EditText` 默认的底部横线，改用自定义 shape 圆角浅灰背景；左侧通过 `drawableLeft` 放置系统自带放大镜图标，并设置图标与文字间距。输入文字固定为纯黑、提示语固定为中灰，保证在浅灰背景上清晰可辨。

##### 运行截图

![搜索框圆角样式](docs/screenshots/列表摘要界面.png)

##### 核心代码

圆角背景 `res/drawable/search_box_bg.xml`：

```xml
<shape xmlns:android="http://schemas.android.com/apk/res/android"
    android:shape="rectangle">

    <solid android:color="#F2F3F5" />

    <corners android:radius="20dp" />

    <padding
        android:left="12dp"
        android:right="12dp"
        android:top="10dp"
        android:bottom="10dp" />
</shape>
```

搜索框（`res/layout/notes_list.xml`）：

```xml
<EditText
    android:id="@+id/search_input"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:layout_margin="6dip"
    android:hint="@string/search_hint"
    android:textColor="#FF000000"
    android:textColorHint="#FF666666"
    android:singleLine="true"
    android:inputType="text"
    android:imeOptions="actionSearch"
    android:background="@drawable/search_box_bg"
    android:drawableLeft="@android:drawable/ic_menu_search"
    android:drawablePadding="8dp" />
```

---

#### 3.3.3 编辑页独立标题行

##### 功能描述

编辑页面最上方新增一行独立的标题输入框，位于正文之上：字号 20sp、加粗，与正文之间保留较大间距。打开已有笔记时标题回填到标题框；保存时标题与正文一起写回数据库；新建笔记若标题留空，自动取正文前 30 个字作为标题（超过 30 字且在 30 字内存在空格时，截到最后一个空格为止）。

##### 运行截图

![编辑页独立标题行](docs/screenshots/编辑页独立标题行.png)

##### 核心代码

编辑页布局 `res/layout/note_editor.xml`：

```xml
<!-- 独立标题行：位于正文上方，与正文之间留较大间距 -->
<EditText
    android:id="@+id/title_edit"
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:background="@android:color/transparent"
    android:hint="@string/title_hint"
    android:textSize="20sp"
    android:textStyle="bold"
    android:singleLine="true"
    android:ellipsize="end"
    android:paddingLeft="10dp"
    android:paddingRight="10dp"
    android:paddingTop="12dp"
    android:paddingBottom="16dp"
    android:capitalize="sentences"
    android:imeOptions="actionNext" />
```

标题回填（`NoteEditor.java` 的 `onResume()`）：

```java
// Fill the in-page title field; the system's default "Untitled" shows as empty.
String systemUntitled = getString(android.R.string.untitled);
mTitle.setText(systemUntitled.equals(title) ? "" : title);
```

空标题兜底取正文前 30 字（`NoteEditor.java` 的 `updateNote()`）：

```java
String trimmedTitle = title == null ? "" : title.trim();

// 新建笔记标题为空时，取正文开头作为初始标题
if (mState == STATE_INSERT && trimmedTitle.isEmpty()) {
    int length = text.length();
    trimmedTitle = text.substring(0, Math.min(30, length));
    if (length > 30) {
        int lastSpace = trimmedTitle.lastIndexOf(' ');
        if (lastSpace > 0) {
            trimmedTitle = trimmedTitle.substring(0, lastSpace);
        }
    }
}

values.put(NotePad.Notes.COLUMN_NAME_TITLE, trimmedTitle);
```

---

#### 3.3.4 批量多选删除

##### 功能描述

顶栏菜单进入多选模式后，点击列表行即可勾选 / 取消勾选，被勾选行高亮显示；顶栏出现删除图标，其标题文案为「删除所选（N 条）」，随勾选数量实时更新，未勾选时不可用。选择「取消」退出多选且不删除任何笔记。多选模式下隐藏「新建笔记」「粘贴」菜单项，并屏蔽长按上下文菜单，避免操作冲突。

##### 运行截图

![批量多选删除](docs/screenshots/批量删除1.png)
![批量多选删除](docs/screenshots/批量删除2.png)

##### 核心代码

多选模式进入 / 退出 / 删除（`NotesList.java`）：

```java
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
```

多选模式下点击行改为勾选，而不是打开笔记（`NotesList.java` 的 `onListItemClick()`）：

```java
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
    // ...普通模式下进入编辑页
}
```

菜单可见性切换（`NotesList.java` 的 `onPrepareOptionsMenu()`）：

```java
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
```

---

## 四、工程结构与关键文件

| 文件 | 职责 |
|---|---|
| `NotesList.java` | 笔记列表界面：查询过滤、时间戳格式化、摘要、待办勾选与筛选、批量删除、导出 |
| `NoteEditor.java` | 笔记编辑界面：标题/正文编辑、待办完成开关、保存与回退 |
| `NotePad.java` | 数据表契约：URI、MIME 类型、列名常量 |
| `NotePadProvider.java` | `ContentProvider`：SQLite 增删改查、数据库建表与升级迁移、文本流导出 |
| `res/layout/notes_list.xml` | 列表页布局：搜索框、筛选标签、列表 |
| `res/layout/noteslist_item.xml` | 列表项布局：勾选框、标题行、时间戳、摘要行 |
| `res/layout/note_editor.xml` | 编辑页布局：标题输入行、正文编辑区 |
| `res/menu/list_context_menu.xml` | 长按上下文菜单：打开、复制、导出 TXT/MD、删除 |
| `res/menu/list_options_menu.xml` | 顶栏菜单：新建、粘贴、批量删除、删除所选、取消 |
| `res/menu/editor_options_menu.xml` | 编辑页菜单：保存、回退、删除、标记完成 |
| `res/values/strings.xml` | 界面文案与提示语 |
