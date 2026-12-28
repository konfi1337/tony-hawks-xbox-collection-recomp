package com.thxc.recomp;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.transition.ChangeBounds;
import android.transition.TransitionManager;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.Locale;
import java.util.concurrent.Executors;

public final class LauncherActivity extends Activity {
    private static final String XBE_SHA256 =
            "21f939d6e19b7e5d86efdb702e6f7efad74a3c1db963eb153ad9748dd12056b8";
    private static final String THPS4_XBE_SHA1 = "22607a9c6da95813884139e8a20971c4c3d23517";
    private static final String PREF_THPS4_IMAGE = "thps4Image";
    private static final File SHARED_STORAGE = Environment.getExternalStorageDirectory();
    private static final File THPS4_FOLDER = GameStorage.folder(SHARED_STORAGE, "THPS4");
    private static final String GITHUB = "https://github.com/konfi1337";
    private static final String UPSTREAM = "https://github.com/UnknuwProjects/THPS4-Port-Android";
    private static final String PREF_GAME = "selectedGame";
    private static final String PREF_LANGUAGE = "language";
    static final String PREF_TOUCH_THEME = "touchTheme";
    private static final String PREF_MOTION_SPEED = "motionSpeed";
    private static final int[] MOTION_SPEEDS = {0, 50, 75, 100, 125, 150, 175, 200};
    private static final PathInterpolator MOTION_EASE = new PathInterpolator(0.2f, 0f, 0f, 1f);
    static final String EXTRA_GAME_IMAGE = "com.thxc.recomp.GAME_IMAGE";
    static final String EXTRA_PRESET = "com.thxc.recomp.CONTROL_PRESET";
    static final String EXTRA_RENDER = "com.thxc.recomp.RENDER_SCALE";
    static final String EXTRA_MODS = "com.thxc.recomp.MODS_MODE";
    private static final int IMPORT_MOD_BASE = 100;
    private static final int IMPORT_SAVE_BASE = 300;
    private static final int EXPORT_SAVE_BASE = 310;
    private static final int IMPORT_IMAGE = 72;
    private static final int IMPORT_WALLPAPER = 73;
    private static final int IMPORT_THPS4_IMAGE = 74;
    private static final int IMPORT_THUG_IMAGE = 75;
    private static final int IMPORT_THPS3_IMAGE = 77;
    private static final String THPS3_XBE_SHA256 = "7383dc4d271aa0a25ff82bded14b25f3cedaef9ca67dd37c73470b6f2112a5c0";
    private static final int IMPORT_THAW_IMAGE = 76;
    private static final String THAW_XBE_SHA256 = "b88da1b67272eabae3f0a74f11e063ed4e74421809fa94b5a52af79e453424c8";
    private static final int[] RENDER_SCALES = {0, 100, 125, 150, 200};
    private static final int PAPER = Color.rgb(249, 246, 232);
    private static final int INK = Color.rgb(20, 20, 19);
    private static final int GOLD = Color.rgb(246, 204, 48);

    private SharedPreferences launcherPreferences;
    private enum Language {
        EN("en", "English"), RU("ru", "Русский"), ID("id", "Bahasa Indonesia"),
        ES("es", "Español"), PT("pt-BR", "Português (Brasil)");

        final String tag, title;
        Language(String tag, String title) { this.tag = tag; this.title = title; }
        static Language restore(String tag) {
            for (Language value : values()) if (value.tag.equals(tag)) return value;
            return EN;
        }
    }
    private Language language;

    static void returnFromGame(Activity game) {
        if (game.isFinishing()) return;
        game.startActivity(new Intent(game, LauncherActivity.class).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        game.finish();
    }
    private boolean compiling;
    private int fileCheck;
    private Section section = Section.HOME;
    private GameTitle game;
    private Theme theme;
    private int accent;
    private boolean landscape;
    private LinearLayout shell;
    private LinearLayout dock;
    private boolean importingWallpaper;
    private Preset preset;
    private final NavTab[] tabs = new NavTab[3];
    private ImageButton quickButton;
    private LinearLayout dockPill;
    private int motionSpeed;
    private boolean importing;
    private int renderScale;
    private TextView modList;
    private Button importButton;
    private ScrollView body;
    private ImageView artwork;
    private ImageView departingArtwork;
    private Button start;
    private Button touchThemeButton;
    private Button autosaveButton;
    private Button wallpaperButton;
    private TextView status;
    private TextView xbeStatus;
    private TextView storageNotice;
    private TextView dataStatus;
    private Button accessButton;
    private Message currentStatus;
    private Object[] statusArgs = {};

    private enum Section {
        HOME(Message.HOME, R.drawable.nav_home), THEMES(Message.THEMES, R.drawable.nav_themes),
        MODS(Message.MODS, R.drawable.nav_mods), QUICK(Message.QUICK, R.drawable.nav_settings);

        final Message label;
        final int icon;
        Section(Message label, int icon) { this.label = label; this.icon = icon; }
    }

    private enum GameTitle {
        THUG2("Tony Hawk’s Underground 2", "title_logo.webp", "theme", "imageName", IMPORT_IMAGE),
        THPS4("Tony Hawk’s Pro Skater 4", "thps4_logo.webp", "thps4Theme", PREF_THPS4_IMAGE, IMPORT_THPS4_IMAGE),
        THUG("Tony Hawk’s Underground", "thug_logo.png", "thugTheme", "thugImage", IMPORT_THUG_IMAGE),
        THAW("Tony Hawk’s American Wasteland", "thaw_logo.png", "thawTheme", "thawImage", IMPORT_THAW_IMAGE),
        THPS3("Tony Hawk’s Pro Skater 3", "thps3_logo.png", "thps3Theme", "thps3Image", IMPORT_THPS3_IMAGE);

        final String title;
        final String logo;
        final String themeKey;

        final String imageKey;
        final int imageRequest;

        GameTitle(String title, String logo, String themeKey, String imageKey, int imageRequest) {
            this.title = title;
            this.logo = logo;
            this.themeKey = themeKey;
            this.imageKey = imageKey;
            this.imageRequest = imageRequest;
        }

        File folder() { return GameStorage.folder(SHARED_STORAGE, name()); }

        static GameTitle restore(String value) {
            for (GameTitle choice : values()) if (choice.name().equals(value)) return choice;
            return THUG2;
        }
    }

    private enum Theme {
        DARK(Message.DARK_BACKGROUND, "dark-grey", GOLD),
        CUSTOM(Message.CUSTOM_WALLPAPER, "user-wallpaper", GOLD),
        CLASSIC(Message.CLASSIC, "skate_collage.webp", GOLD),
        BOSTON(Message.BOSTON, "boston.webp", 0xFFFFB46B),
        BARCELONA(Message.BARCELONA, "barcelona.webp", 0xFFFFB0B5),
        BERLIN(Message.BERLIN, "berlin.webp", 0xFFBBDCFF),
        GRAFFITI(Message.GRAFFITI, "graffiti.webp", 0xFFD8F56D),
        TEAM_STICKERS(Message.TEAM_STICKERS, "team_stickers.webp", 0xFFFFDE63, GameTitle.THUG2),
        TONY_HAWK(Message.TONY_HAWK, "tony_hawk.webp", 0xFF7DE6DB, GameTitle.THUG2),
        BAM_RODNEY(Message.BAM_RODNEY, "bam_rodney.webp", 0xFFFF9EAD, GameTitle.THUG2),
        PRO_TONY(Message.TONY_HAWK, "thps4_tony.webp", 0xFFFFC078, GameTitle.THPS4),
        PRO_RODNEY(Message.THPS4_RODNEY, "thps4_rodney.webp", 0xFFD8B6EE, GameTitle.THPS4),
        PRO_BOB(Message.THPS4_BOB, "thps4_bob.webp", 0xFFA9D4EA, GameTitle.THPS4),
        THUG_MUSKA(Message.CHAD_MUSKA, "thug_muska.webp", 0xFFFFB784, GameTitle.THUG),
        THUG_MULLEN(Message.THPS4_RODNEY, "thug_mullen.webp", 0xFFC9DACF, GameTitle.THUG),
        THUG_HAWK(Message.TONY_HAWK, "thug_hawk.webp", 0xFFFFCD93, GameTitle.THUG),
        THAW_PLAYLIST(Message.THAW_PLAYLIST, "thaw_playlist.jpg", 0xFFFFD35C, GameTitle.THAW),
        THAW_HOLLYWOOD(Message.THAW_HOLLYWOOD, "thaw_hollywood.jpg", 0xFFFF8CBC, GameTitle.THAW),
        THAW_LA_SUNSET(Message.THAW_LA_SUNSET, "thaw_la_sunset.webp", 0xFFFFB46B, GameTitle.THAW),
        THAW_CONCRETE_CHANNEL(Message.THAW_CONCRETE_CHANNEL, "thaw_concrete_channel.webp", 0xFF79E0EB, GameTitle.THAW),
        THAW_NEON_SKATESHOP(Message.THAW_NEON_SKATESHOP, "thaw_neon_skateshop.webp", 0xFFFF85B6, GameTitle.THAW);

        final Message label;
        final String asset;
        final int accent;
        final List<GameTitle> games;

        Theme(Message label, String asset, int accent, GameTitle... games) {
            this.label = label;
            this.asset = asset;
            this.accent = accent;
            this.games = List.of(games);
        }

        boolean availableFor(GameTitle game) { return games.isEmpty() || games.contains(game); }

        static Theme defaultFor(GameTitle game) { return DARK; }

        static Theme restore(String asset, GameTitle game) {
            for (Theme theme : values()) {
                if (theme.asset.equals(asset) && theme.availableFor(game)) return theme;
            }
            return defaultFor(game);
        }
    }

    // Ordinals match controls::TouchTheme and its saved control profiles.
    private enum TouchTheme {
        CLASSIC(Message.TOUCH_CLASSIC), MINIMAL(Message.TOUCH_MINIMAL), THUG2(Message.TOUCH_THUG2),
        XBOX(Message.TOUCH_XBOX), PLAYSTATION(Message.TOUCH_PLAYSTATION),
        HIGH_CONTRAST(Message.TOUCH_HIGH_CONTRAST), DECK_STICKERS(Message.TOUCH_DECK_STICKERS),
        HANDHELD(Message.TOUCH_HANDHELD);

        final Message label;
        TouchTheme(Message label) { this.label = label; }
    }

    static int readTouchTheme(SharedPreferences preferences) {
        int value = preferences.getInt(PREF_TOUCH_THEME, -1);
        return value >= 0 && value < TouchTheme.values().length ? value : -1;
    }

    static synchronized int resolveTouchTheme(SharedPreferences preferences, int legacy) {
        int theme = readTouchTheme(preferences);
        if (theme >= 0) return theme;
        writeTouchTheme(preferences, legacy);
        return legacy;
    }

    static synchronized void writeTouchTheme(SharedPreferences preferences, int theme) {
        if (theme >= 0 && theme < TouchTheme.values().length) {
            preferences.edit().putInt(PREF_TOUCH_THEME, theme).apply();
        }
    }

    // Stable IDs passed to native LauncherPreset. Old preset 3 was Gamepad.
    private enum Preset {
        AUTO(0, Message.AUTO), SCREEN(1, Message.SCREEN), GAMEPAD(2, Message.GAMEPAD);
        final int id;
        final Message label;
        Preset(int id, Message label) { this.id = id; this.label = label; }

        static Preset restore(SharedPreferences prefs) {
            int id = prefs.getInt("inputMode", -1);
            for (Preset mode : values()) if (mode.id == id) return mode;
            return switch (prefs.getInt("preset", 0)) {
                case 3 -> GAMEPAD;
                case 1, 2 -> SCREEN;
                default -> AUTO;
            };
        }
    }

    private enum Message {
        WELCOME_TITLE("Добро пожаловать в THXC", "Welcome to THXC", "Selamat datang di THXC", "Te damos la bienvenida a THXC", "Boas-vindas ao THXC"),
        WELCOME_NOTE("Выбери один или несколько образов Xbox ISO/XISO. THXC распознает игры и предложит добавить их в коллекцию.", "Select one or more Xbox ISO/XISO files. THXC will identify the games before import.", "Pilih satu atau beberapa ISO/XISO Xbox. THXC akan mengenali game sebelum impor.", "Elige uno o varios ISO/XISO de Xbox. THXC identificará los juegos antes de importar.", "Escolha um ou mais ISO/XISO de Xbox. O THXC identificará os jogos antes de importar."),
        ADD_GAMES("Добавить игры", "Add games", "Tambah game", "Añadir juegos", "Adicionar jogos"),
        SKIP_WELCOME("Пропустить", "Skip", "Lewati", "Omitir", "Pular"),
        LOCAL_ONLY("Сначала скачай файл на устройство", "Download the file to your device first", "Unduh file ke perangkat dahulu", "Descarga el archivo primero", "Baixe o arquivo primeiro"),
        DUPLICATE_IMAGE("Повтор игры · выбери один образ", "Duplicate game · select one image", "Game duplikat · pilih satu", "Juego duplicado · elige uno", "Jogo duplicado · escolha um"),
        BAD_REVISION("Версия игры не поддерживается", "Unsupported game revision", "Versi game tidak didukung", "Versión no compatible", "Versão incompatível"),
        SCAN_IMAGES("Проверка образов %1$d/%2$d", "Checking images %1$d/%2$d", "Memeriksa %1$d/%2$d", "Verificando %1$d/%2$d", "Verificando %1$d/%2$d"),
        MOVE_LOCAL("Переместить локальные файлы вместо копирования", "Move local files instead of copying", "Pindahkan file lokal tanpa menyalin", "Mover archivos locales en vez de copiar", "Mover arquivos locais em vez de copiar"),
        MOVE_WARNING("После перемещения файлов в THXC их не будет в исходной папке. Если перемещение недоступно, останется копия.", "Moved files will leave their original folder. If moving is unavailable, the original is kept.", "File yang dipindah akan hilang dari folder asal. Jika gagal, file asli tetap ada.", "Se quitarán los archivos movidos de la carpeta original. Si no se pueden mover, se guardará el original.", "Arquivos movidos sairão da pasta original. Se não for possível mover, o original será mantido."),
        MOVE_ACCEPT("Переместить", "Move", "Pindahkan", "Mover", "Mover"),
        BACK_SELECTION("Вернуться к выбору", "Back to selection", "Kembali ke pilihan", "Volver a la selección", "Voltar à seleção"),
        IMPORT_SELECTED("Импортировать выбранные", "Import selected", "Impor pilihan", "Importar selección", "Importar seleção"),
        BATCH_SPACE("Для копирования %1$s · свободно %2$s", "Copy size %1$s · free %2$s", "Salin %1$s · tersedia %2$s", "Copia %1$s · libre %2$s", "Cópia %1$s · livre %2$s"),
        BATCH_PROGRESS("Импорт %1$d/%2$d · %3$s · %4$d%%", "Import %1$d/%2$d · %3$s · %4$d%%", "Impor %1$d/%2$d · %3$s · %4$d%%", "Importando %1$d/%2$d · %3$s · %4$d%%", "Importando %1$d/%2$d · %3$s · %4$d%%"),
        COPY_OK("Скопировано, оригинал сохранён", "Copied, original kept", "Disalin, file asli disimpan", "Copiado, original conservado", "Copiado, original mantido"),
        SETTINGS_FILES("Настройки игр и лаунчера", "Game and launcher settings", "Pengaturan game dan peluncur", "Ajustes de juegos e iniciador", "Configurações dos jogos e do launcher"),
        SETTINGS_IMPORT("Импорт настроек ZIP", "Import settings ZIP", "Impor pengaturan ZIP", "Importar ajustes ZIP", "Importar ajustes ZIP"),
        SETTINGS_UNDO("Отменить последний импорт настроек", "Undo last settings import", "Batalkan impor pengaturan terakhir", "Deshacer la última importación de ajustes", "Desfazer última importação de ajustes"),
        SETTINGS_BACK("Вернуть настройки выбранных при импорте разделов? Более поздние изменения в них будут потеряны.", "Restore the previously imported sections to their earlier settings? Later edits in those sections will be lost.", "Pulihkan bagian yang diimpor? Perubahan setelah impor akan hilang.", "¿Restaurar las secciones importadas? Se perderán los cambios posteriores en ellas.", "Restaurar as seções importadas? Alterações posteriores nelas serão perdidas."),
        SETTINGS_SCOPE("Выбери, что заменить. Перед импортом THXC сохранит одну копию для отката. Сейвы и игровое время не изменятся.", "Choose what to replace. THXC keeps one backup for undo. Saves and playtime stay untouched.", "Pilih bagian yang diganti. THXC menyimpan satu cadangan. Save dan waktu bermain tidak berubah.", "Elige qué reemplazar. THXC guarda una copia para deshacer. Se conservan partidas y tiempo.", "Escolha o que substituir. O THXC guarda uma cópia para desfazer. Saves e tempo serão mantidos."),
        SETTINGS_INVALID("Не удалось прочитать ZIP настроек THXC. Проверь архив.", "Could not read the THXC settings ZIP. Check the archive.", "ZIP pengaturan THXC tidak terbaca.", "No se pudo leer el ZIP de ajustes de THXC.", "Não foi possível ler o ZIP de ajustes do THXC."),
        LAUNCHER_ONLY("Лаунчер и обои", "Launcher and themes", "Peluncur dan tema", "Iniciador y temas", "Launcher e temas"),
        CLEAR_SELECTION("Снять выделение", "Clear selection", "Batalkan pilihan", "Desmarcar todo", "Desmarcar tudo"),
        SELECT_ALL_SETTINGS("Выбрать всё", "Select all", "Pilih semua", "Seleccionar todo", "Selecionar tudo"),
        APPLY_SETTINGS("Восстановить выбранное", "Restore selected", "Pulihkan pilihan", "Restaurar selección", "Restaurar seleção"),
        SETTINGS_DONE("Настройки восстановлены", "Settings restored", "Pengaturan dipulihkan", "Ajustes restaurados", "Ajustes restaurados"),
        SETTINGS_EXPORT("Экспорт всех настроек ZIP", "Export all settings ZIP", "Ekspor semua pengaturan ZIP", "Exportar todos los ajustes ZIP", "Exportar configurações ZIP"),
        GAME_RESET("Сбросить настройки игры", "Reset game settings", "Atur ulang game", "Restablecer ajustes del juego", "Redefinir ajustes do jogo"),
        RESET_NOTE("Сбросить параметры и управление выбранной игры? Сохранения, время, установленные моды и общие настройки останутся.", "Reset settings and controls for this game? Saves, playtime, installed mods and global preferences will stay.", "Atur ulang kontrol dan pengaturan game ini? Save, waktu, mod dan pengaturan umum tetap ada.", "¿Restablecer ajustes y controles? Se conservan partidas, tiempo, mods y ajustes globales.", "Redefinir ajustes e controles? Saves, tempo, mods e ajustes globais serão mantidos."),
        RESET_OK("Настройки %s сброшены", "%s settings reset", "Pengaturan %s diatur ulang", "Ajustes de %s restablecidos", "Ajustes de %s redefinidos"),
        PLAY_ALL("Общее игровое время", "Total playtime", "Total waktu bermain", "Tiempo total de juego", "Tempo total de jogo"),
        SETTINGS_ERROR("Проверь файл настроек и доступ к памяти", "Check the settings file and storage access", "Periksa file dan akses penyimpanan", "Revisa el archivo y los permisos", "Confira o arquivo e as permissões"),
        LAYOUT_EXPORT("Экспорт раскладки и отправка", "Export and share layout", "Ekspor dan bagikan tata letak", "Exportar y compartir controles", "Exportar e compartilhar controles"),
        LAYOUT_IMPORT("Импорт раскладки", "Import layout", "Impor tata letak", "Importar controles", "Importar controles"),
        LAYOUT_UNDO("Вернуть предыдущую раскладку", "Restore previous layout", "Pulihkan tata letak sebelumnya", "Restaurar controles anteriores", "Restaurar controles anteriores"),
        LAYOUT_NOTE("Раскладка применится при следующем запуске. Предыдущую можно вернуть.", "The layout applies on next launch. You can restore the previous layout.", "Berlaku saat game dibuka lagi. Tata letak lama dapat dipulihkan.", "Se aplicará al reiniciar. Puedes restaurar los controles anteriores.", "Será aplicado ao reiniciar. Você pode restaurar os controles anteriores."),
        LAYOUT_SAVED("Раскладка сохранена", "Layout saved", "Tata letak disimpan", "Controles guardados", "Controles salvos"),
        CONFIG_WARNING("В архиве есть имена файлов и личные настройки. Проверь их перед отправкой.", "Check file names and personal preferences before sharing.", "Periksa nama file dan pengaturan sebelum berbagi.", "Revisa los nombres y ajustes personales antes de compartir.", "Confira nomes e preferências antes de compartilhar."),
        MANAGE("Менеджер сохранений", "Manage saves", "Kelola save", "Gestionar partidas", "Gerenciar saves"),
        EMPTY_SLOTS("Нет сохранений", "No saves", "Belum ada save", "Sin partidas", "Sem saves"),
        REMOVE_SLOT("Удалить слот", "Delete slot", "Hapus slot", "Eliminar partida", "Excluir slot"),
        BACKUP_HINT("Перед удалением будет создана копия для восстановления.", "A backup will be created before deletion.", "Cadangan dibuat sebelum dihapus.", "Se creará una copia antes de eliminar.", "Uma cópia será criada antes de excluir."),
        RESTORE_SLOT("Восстановить из копии", "Restore backup", "Pulihkan cadangan", "Restaurar copia", "Restaurar cópia"),
        ALL_SLOTS("Все слоты", "All slots", "Semua slot", "Todas las partidas", "Todos os slots"),
        PLAY_STATS("Всего %1$s · Сеанс %2$s\nПоследний запуск %3$s", "Total %1$s · Session %2$s\nLast launch %3$s", "Total %1$s · Sesi %2$s\nTerakhir %3$s", "Total %1$s · Sesión %2$s\nÚltimo inicio %3$s", "Total %1$s · Sessão %2$s\nÚltimo início %3$s"),
        STORAGE_STATS("Свободно %1$s · Для компиляции нужно %2$s", "Free %1$s · Compilation needs %2$s", "Tersedia %1$s · Kompilasi perlu %2$s", "Libre %1$s · Compilación requiere %2$s", "Livre %1$s · Compilação requer %2$s"),
        SPACE_LOW("Недостаточно места. Нужно %1$s, свободно %2$s.", "Storage low. Need %1$s, free %2$s.", "Perlu %1$s, tersedia %2$s.", "Se necesitan %1$s, libres %2$s.", "Necessário %1$s, livre %2$s."),
        LOG_EXPORT("Экспорт логов ZIP", "Export logs ZIP", "Ekspor log ZIP", "Exportar registros ZIP", "Exportar logs ZIP"),
        NO_LOGS("Логов нет. Сохранены только сведения об устройстве.", "No logs found. Only device information saved.", "Log kosong. Hanya info perangkat disimpan.", "Sin registros. Solo se guardaron datos del dispositivo.", "Sem logs. Apenas dados do dispositivo salvos."),
        LOG_READY("ZIP сохранён", "ZIP saved", "ZIP disimpan", "ZIP guardado", "ZIP salvo"),
        LOG_HINT("Логи могут содержать пути к файлам и сведения об устройстве.", "Logs may contain file paths and device details.", "Log dapat berisi jalur file dan info perangkat.", "Los registros pueden incluir rutas y datos del dispositivo.", "Logs podem conter caminhos e dados do dispositivo."),
        SHARE_LOG("Поделиться", "Share", "Bagikan", "Compartir", "Compartilhar"),
        LOG_ERROR("Ошибка экспорта логов", "Log export failed", "Ekspor log gagal", "Error al exportar registros", "Erro ao exportar logs"),
        SAVE_BACKUPS("Сохранения", "Save backups", "Cadangan penyimpanan", "Copias de partidas", "Cópias de saves"),
        SAVE_IMPORT("Импорт ZIP", "Import ZIP", "Impor ZIP", "Importar ZIP", "Importar ZIP"),
        SAVE_EXPORT("Экспорт ZIP", "Export ZIP", "Ekspor ZIP", "Exportar ZIP", "Exportar ZIP"),
        SAVE_BACKUP_HINT("Существующие слоты сохраняются. Импортируй архив выбранной игры.",
                "Existing slots are preserved. Import an archive for the selected game.",
                "Slot yang ada dipertahankan. Impor arsip untuk game yang dipilih.",
                "Se conservan las partidas existentes. Importa un archivo del juego seleccionado.",
                "Os slots existentes são preservados. Importe um arquivo do jogo selecionado."),
        SAVE_BUSY("Обрабатываю сохранения…", "Processing saves…", "Memproses save…", "Procesando partidas…", "Processando saves…"),
        SAVE_IMPORTED("Импортировано слотов: %1$d. Пропущено: %2$d.", "Slots imported: %1$d. Skipped: %2$d.",
                "Slot diimpor: %1$d. Dilewati: %2$d.", "Partidas importadas: %1$d. Omitidas: %2$d.",
                "Slots importados: %1$d. Ignorados: %2$d."),
        SAVE_EXPORTED("Архив сохранений экспортирован.", "Save archive exported.", "Arsip save diekspor.",
                "Archivo de partidas exportado.", "Arquivo de saves exportado."),
        SAVE_ERROR("Не удалось обработать архив. Проверь игру, содержимое и доступ к файлу.",
                "Could not process the archive. Check the game, archive and file access.",
                "Arsip gagal diproses. Periksa game, arsip, dan akses berkas.",
                "No se pudo procesar el archivo. Revisa el juego, el archivo y el acceso.",
                "Não foi possível processar o arquivo. Verifique o jogo, o arquivo e o acesso."),
        HOME("Главная", "Home",
                "Beranda",
                "Inicio",
                "Início"),
        THEMES("Темы", "Themes",
                "Tema",
                "Temas",
                "Temas"),
        LAUNCHER_THEMES("Оформление лаунчера", "Launcher appearance",
                "Tampilan peluncur",
                "Aspecto del lanzador",
                "Aparência do inicializador"),
        CUSTOM_WALLPAPER("Свой фон", "Custom wallpaper",
                "Wallpaper khusus",
                "Fondo personalizado",
                "Papel de parede personalizado"),
        PICK_WALLPAPER("Выбрать свой фон", "Choose a wallpaper",
                "Pilih wallpaper",
                "Elegir fondo",
                "Escolher papel de parede"),
        REPLACE_WALLPAPER("Заменить свой фон", "Replace wallpaper",
                "Ganti wallpaper",
                "Cambiar fondo",
                "Trocar papel de parede"),
        WALLPAPER_LOADING("Загружаю фон…", "Loading wallpaper…",
                "Memuat wallpaper…",
                "Cargando fondo…",
                "Carregando papel de parede…"),
        WALLPAPER_ERROR("Не удалось загрузить изображение.", "Could not load the image.",
                "Gambar gagal dimuat.",
                "No se pudo cargar la imagen.",
                "Não foi possível carregar a imagem."),
        TOUCH_THEME("Тема управления", "Button theme",
                "Tema tombol",
                "Tema de botones",
                "Tema dos botões"),
        TOUCH_CLASSIC("Классическая", "Classic",
                "Klasik",
                "Clásico",
                "Clássico"),
        TOUCH_MINIMAL("Минималистичная", "Minimal",
                "Minimalis",
                "Minimalista",
                "Minimalista"),
        TOUCH_THUG2("THUG2", "THUG2"),
        TOUCH_XBOX("Xbox", "Xbox"),
        TOUCH_PLAYSTATION("PlayStation", "PlayStation"),
        TOUCH_HIGH_CONTRAST("Высокий контраст", "High Contrast",
                "Kontras tinggi",
                "Alto contraste",
                "Alto contraste"),
        TOUCH_DECK_STICKERS("Стикеры на деке", "Deck Stickers",
                "Stiker papan",
                "Pegatinas de tabla",
                "Adesivos de skate"),
        TOUCH_HANDHELD("Карманная консоль", "Handheld",
                "Konsol genggam",
                "Consola portátil",
                "Portátil"),
        QUICK("Быстрые настройки", "Quick settings",
                "Pengaturan cepat",
                "Ajustes rápidos",
                "Configurações rápidas"),
        ABOUT("О проекте", "About",
                "Tentang",
                "Acerca de",
                "Sobre"),
        MOTION_SPEED("Скорость анимаций", "Animation speed",
                "Kecepatan animasi",
                "Velocidad de animación",
                "Velocidade da animação"),
        MOTION_OFF("Выкл.", "Off",
                "Nonaktif",
                "Desactivada",
                "Desativada"),
        MODS("Моды", "Mods",
                "Mod",
                "Mods",
                "Mods"),
        GRAPHICS("Разрешение рендера", "Render resolution",
                "Resolusi render",
                "Resolución de renderizado",
                "Resolução de renderização"),
        FOLLOW_GAME("Из настроек игры", "Use game settings",
                "Ikuti pengaturan game",
                "Usar ajustes del juego",
                "Usar configurações do jogo"),
        RENDER_HINT("100% — разрешение экрана. 125–200% повышают чёткость и нагрузку на GPU. При динамическом разрешении выбранное значение служит верхним пределом.", "100% matches your screen. 125–200% increase clarity and GPU load. With dynamic resolution on, the selected value is the upper limit.",
                "100% sesuai resolusi layar. 125–200% meningkatkan ketajaman dan beban GPU. Jika resolusi dinamis aktif, nilai ini menjadi batas atas.",
                "100% usa la resolución de pantalla. 125–200% aumenta la nitidez y la carga de la GPU. Con resolución dinámica, el valor elegido es el máximo.",
                "100% usa a resolução da tela. 125–200% aumenta a nitidez e a carga da GPU. Com resolução dinâmica, o valor escolhido é o máximo."),
        MOD_MODE("Загрузка модов", "Mod loading",
                "Pemuatan mod",
                "Carga de mods",
                "Carregamento de mods"),
        MOD_ON("Включена", "On",
                "Aktif",
                "Activada",
                "Ativado"),
        MOD_OFF("Выключена", "Off",
                "Nonaktif",
                "Desactivada",
                "Desativado"),
        MOD_FOLDER("Открыть папку Mods", "Open Mods folder",
                "Buka folder Mods",
                "Abrir carpeta Mods",
                "Abrir pasta Mods"),
        MOD_FOLDER_ERROR("Не удалось создать папку Mods.", "Could not create the Mods folder.",
                "Gagal membuat folder Mods.",
                "No se pudo crear la carpeta Mods.",
                "Não foi possível criar a pasta Mods."),
        MOD_IMPORT("Установить из ZIP", "Install from ZIP",
                "Instal dari ZIP",
                "Instalar desde ZIP",
                "Instalar de um ZIP"),
        MOD_IMPORTING("Устанавливаю мод…", "Installing mod…",
                "Menginstal mod…",
                "Instalando mod…",
                "Instalando mod…"),
        MOD_IMPORTED("Мод установлен: %s", "Installed mod: %s",
                "Mod terinstal · %s",
                "Mod instalado · %s",
                "Mod instalado · %s"),
        MOD_BAD_ZIP("В ZIP нужна папка data Xbox-версии или Textures с PNG по хешам.", "The ZIP needs an Xbox data folder or a Textures folder with hash-named PNGs.",
                "ZIP harus berisi folder data Xbox atau folder Textures dengan nama PNG sesuai hash.",
                "El ZIP requiere una carpeta data de Xbox o Textures con archivos PNG nombrados por hash.",
                "O ZIP precisa de uma pasta data do Xbox ou Textures com PNGs nomeados pelo hash."),
        MOD_TOO_BIG("Мод превышает лимит загрузчика.", "The mod exceeds the loader size limit.",
                "Ukuran mod melebihi batas.",
                "El mod supera el tamaño permitido.",
                "O mod ultrapassa o limite de tamanho."),
        MOD_IMPORT_ERROR("Не удалось прочитать или установить ZIP.", "Could not read or install the ZIP.",
                "Gagal membaca atau menginstal ZIP.",
                "No se pudo leer o instalar el ZIP.",
                "Não foi possível ler ou instalar o ZIP."),
        MOD_HINT("Порт читает Xbox-файлы из data и PNG-текстуры по хешам из Textures. Импортируй ZIP или положи распакованный пак в THXC/%s/Mods.", "The port reads Xbox files from data and hash-named PNGs from Textures. Import a ZIP or put an extracted pack in THXC/%s/Mods.",
                "Game membaca berkas Xbox dari data dan PNG bernama hash dari Textures. Impor ZIP atau salin paket yang sudah diekstrak ke THXC/%s/Mods.",
                "Se leen archivos Xbox de data y PNG por hash de Textures. Importa un ZIP o extrae el paquete en THXC/%s/Mods.",
                "O jogo lê arquivos Xbox de data e PNGs por hash de Textures. Importe um ZIP ou extraia o pacote em THXC/%s/Mods."),
        MOD_RESTART("Изменения вступят в силу после перезапуска игры.", "Changes apply after restarting the game.",
                "Mulai ulang game untuk menerapkan perubahan.",
                "Los cambios se aplican al reiniciar el juego.",
                "As alterações entram em vigor ao reiniciar o jogo."),
        MOD_PNG_HINT("PNG подгоняются под размер исходной текстуры. Некоторые сжатые текстуры требуют замены Xbox-файла.", "PNGs are resized to the original texture. Some compressed textures require an Xbox file replacement.",
                "Ukuran PNG disesuaikan dengan tekstur asli. Beberapa tekstur terkompresi memerlukan penggantian berkas Xbox.",
                "Los PNG se adaptan al tamaño original. Algunas texturas comprimidas requieren sustituir el archivo de Xbox.",
                "Os PNGs são redimensionados para o tamanho original. Algumas texturas compactadas exigem a substituição do arquivo Xbox."),
        MOD_PACKS("Найденные паки", "Detected packs",
                "Paket terdeteksi",
                "Paquetes detectados",
                "Pacotes detectados"),
        MOD_LOOSE("Файлы прямо в Mods", "Loose files in Mods",
                "Berkas terpisah di Mods",
                "Archivos sueltos en Mods",
                "Arquivos soltos em Mods"),
        MOD_EMPTY("Подходящие папки пока не найдены.", "No compatible folder layout detected yet.",
                "Belum ada struktur folder yang cocok.",
                "No se encontraron carpetas compatibles.",
                "Nenhuma estrutura de pastas compatível."),
        GAME_FILES("Файлы Xbox-копии", "Xbox game files",
                "Berkas game Xbox",
                "Archivos del juego de Xbox",
                "Arquivos do jogo de Xbox"),
        GAME_TITLE("Игра", "Game",
                "Game",
                "Juego",
                "Jogo"),
        THPS4_OPEN("Запустить THPS4", "Play THPS4",
                "Mainkan THPS4",
                "Jugar a THPS4",
                "Jogar THPS4"),
        THUG_PLAY("Запустить THUG", "Play THUG",
                "Mainkan THUG",
                "Jugar a THUG",
                "Jogar THUG"),
        THUG_OPEN_FOLDER("Открыть папку THUG", "Open THUG folder",
                "Buka folder THUG",
                "Abrir carpeta THUG",
                "Abrir pasta THUG"),
        THPS3_OPEN_FOLDER("Открыть папку THPS3", "Open THPS3 folder",
                "Buka folder THPS3",
                "Abrir carpeta THPS3",
                "Abrir pasta THPS3"),
        THPS3_IMPORTING("Переношу образ в THXC/THPS3…", "Moving image into THXC/THPS3…",
                "Memindahkan image ke THXC/THPS3…",
                "Moviendo imagen a THXC/THPS3…",
                "Movendo imagem para THXC/THPS3…"),
        THPS3_MENU("Играть", "Play",
                "Main",
                "Jugar",
                "Jogar"),
        THPS3_HINT("Выбери европейский ISO / XISO.", "Select the European ISO / XISO.",
                "Pilih ISO / XISO Eropa.",
                "Elige la ISO / XISO europea.",
                "Escolha a ISO / XISO europeia."),
        THAW_OPEN_FOLDER("Открыть папку THAW", "Open THAW folder",
                "Buka folder THAW",
                "Abrir carpeta THAW",
                "Abrir pasta THAW"),
        THAW_IMPORTING("Переношу образ в THXC/THAW…", "Moving image into THXC/THAW…",
                "Memindahkan image ke THXC/THAW…",
                "Moviendo imagen a THXC/THAW…",
                "Movendo imagem para THXC/THAW…"),
        THAW_HINT("Экспериментально: выбери проверенный ISO / XISO American Wasteland.", "Experimental: choose the supported American Wasteland ISO / XISO.",
                "Eksperimental. Pilih ISO / XISO American Wasteland yang didukung.",
                "Experimental. Elige la ISO / XISO compatible de American Wasteland.",
                "Experimental. Escolha a ISO / XISO compatível de American Wasteland."),
        THUG_HINT("Выбери ISO / XISO оригинальной Xbox-версии. При первом запуске THUG соберётся на телефоне.", "Choose the original Xbox ISO / XISO. THUG compiles on the phone on the first launch.",
                "Pilih ISO / XISO Xbox asli. THUG dikompilasi di ponsel saat pertama dijalankan.",
                "Elige la ISO / XISO de Xbox original. THUG se compila en el teléfono al iniciar por primera vez.",
                "Escolha a ISO / XISO do Xbox original. THUG é compilado no celular na primeira execução."),
        THUG_VERIFIED("образ подходит", "image supported",
                "image didukung",
                "imagen admitida",
                "imagem compatível"),
        THUG_RECOGNIZED("Эта ревизия THUG пока не поддерживается.", "This THUG revision is not supported yet.",
                "Revisi THUG ini belum didukung.",
                "Esta revisión de THUG aún no es compatible.",
                "Esta revisão de THUG ainda não é compatível."),
        THUG_UNSUPPORTED_HASH("Новый ISO не поддерживается. SHA-256 XBE: %1$s. Прежний образ остаётся выбранным.", "New ISO is unsupported. XBE SHA-256: %1$s. The previous image remains selected.",
                "ISO baru tidak didukung. SHA-256 XBE · %1$s. Image lama tetap dipilih.",
                "ISO no compatible. SHA-256 del XBE · %1$s. Se mantiene la imagen anterior.",
                "ISO incompatível. SHA-256 do XBE · %1$s. A imagem anterior foi mantida."),
        THUG_WRONG_GAME("В образе не найден Xbox-диск первой Tony Hawk’s Underground.", "This image does not contain Tony Hawk’s Underground for the original Xbox.",
                "Image ini tidak berisi Tony Hawk’s Underground untuk Xbox asli.",
                "La imagen no contiene Tony Hawk’s Underground para la Xbox original.",
                "A imagem não contém Tony Hawk’s Underground para o Xbox original."),
        THUG_IMPORTING("Переношу образ в THXC/THUG…", "Moving image into THXC/THUG…",
                "Memindahkan image ke THXC/THUG…",
                "Moviendo imagen a THXC/THUG…",
                "Movendo imagem para THXC/THUG…"),
        TOUCH_THEME_SAVE_ERROR("Не удалось сохранить тему кнопок.", "Could not save the touch theme.",
                "Gagal menyimpan tema tombol.",
                "No se pudo guardar el tema de botones.",
                "Não foi possível salvar o tema dos botões."),
        CHAD_MUSKA("Чад Маска", "Chad Muska"),
        THAW_PLAYLIST("Плейлист скейтеров", "Skaters’ Playlist",
                "Daftar putar skater",
                "Lista de los skaters",
                "Playlist dos skatistas"),
        THAW_HOLLYWOOD("Голливуд", "Hollywood"),
        THAW_LA_SUNSET("Закат в Лос-Анджелесе", "Los Angeles Sunset",
                "Senja Los Angeles",
                "Atardecer en Los Ángeles",
                "Pôr do sol em Los Angeles"),
        THAW_CONCRETE_CHANNEL("Скейт-спот в бетонном канале", "Concrete Channel",
                "Kanal beton",
                "Canal de hormigón",
                "Canal de concreto"),
        THAW_NEON_SKATESHOP("Ночной скейт-шоп", "Neon Skate Shop",
                "Toko skate neon",
                "Tienda de skate de neón",
                "Loja de skate neon"),
        THPS4_RODNEY("Родни Маллен", "Rodney Mullen"),
        THPS4_BOB("Боб Бёрнквист", "Bob Burnquist"),
        STORAGE_FOLDERS_ERROR("Не удалось подготовить папки в THXC.", "Could not prepare the folders in THXC.",
                "Gagal menyiapkan folder di THXC.",
                "No se pudieron preparar las carpetas de THXC.",
                "Não foi possível preparar as pastas em THXC."),
        LEGACY_FOLDER("Старая папка %1$s/ сохранена. Проверь файлы и сохранения в THXC/%1$s/.", "The old %1$s/ folder is still present. Check your files and saves in THXC/%1$s/.",
                "Folder lama %1$s/ tetap ada. Periksa berkas dan simpanan di THXC/%1$s/.",
                "Se conserva la carpeta %1$s/. Revisa tus archivos y partidas en THXC/%1$s/.",
                "A pasta antiga %1$s/ foi mantida. Verifique seus arquivos e jogos salvos em THXC/%1$s/."),
        THPS4_WRONG_VERSION("Для THPS4 нужна поддерживаемая USA-ревизия оригинального Xbox.", "THPS4 requires the supported original Xbox USA revision.",
                "THPS4 memerlukan revisi AS Xbox asli yang didukung.",
                "THPS4 requiere la revisión de EE. UU. compatible de Xbox original.",
                "THPS4 requer a revisão americana compatível do Xbox original."),
        THPS4_IMPORTING("Переношу образ в THXC/THPS4…", "Moving image into THXC/THPS4…",
                "Memindahkan image ke THXC/THPS4…",
                "Moviendo imagen a THXC/THPS4…",
                "Movendo imagem para THXC/THPS4…"),
        THPS4_OPEN_FOLDER("Открыть папку THPS4", "Open THPS4 folder",
                "Buka folder THPS4",
                "Abrir carpeta THPS4",
                "Abrir pasta THPS4"),
        THPS4_EXTRACTED_FOUND("В THXC/THPS4/ найдены распакованные файлы.", "Extracted files found in THXC/THPS4/.",
                "Berkas hasil ekstraksi ditemukan di THXC/THPS4/.",
                "Archivos extraídos en THXC/THPS4/.",
                "Arquivos extraídos encontrados em THXC/THPS4/."),
        THPS4_ISO_FOUND("В THXC/THPS4/ найден образ ISO / XISO.", "An ISO / XISO image was found in THXC/THPS4/.",
                "ISO / XISO ditemukan di THXC/THPS4/.",
                "ISO / XISO encontrada en THXC/THPS4/.",
                "ISO / XISO encontrada em THXC/THPS4/."),
        THPS4_FILES_MISSING("В памяти телефона в THXC/THPS4/ файлы пока не найдены.", "No game files found in THXC/THPS4/ on internal storage.",
                "Tidak ada berkas game di THXC/THPS4/ pada penyimpanan internal.",
                "Faltan archivos en THXC/THPS4/ del almacenamiento interno.",
                "Nenhum arquivo de jogo em THXC/THPS4/ no armazenamento interno."),
        THPS4_ACCESS_REQUIRED("Разреши доступ к файлам, чтобы проверить папку THXC/THPS4/.", "Allow file access to check the THXC/THPS4/ folder.",
                "Izinkan akses berkas untuk memeriksa THXC/THPS4/.",
                "Permite el acceso a archivos para comprobar THXC/THPS4/.",
                "Permita o acesso aos arquivos para verificar THXC/THPS4/."),
        THPS4_HINT("Используй THXC/THPS4/ или THXC/THPS4/assets для своей Xbox-копии. Первый запуск подготавливает код игры на телефоне.", "Use THXC/THPS4/ or THXC/THPS4/assets for your Xbox copy. The first launch prepares the game code on the phone.",
                "Simpan salinan Xbox di THXC/THPS4/ atau THXC/THPS4/assets. Kode game disiapkan di ponsel saat pertama dijalankan.",
                "Guarda tu copia de Xbox en THXC/THPS4/ o THXC/THPS4/assets. El primer inicio prepara el código en el teléfono.",
                "Use THXC/THPS4/ ou THXC/THPS4/assets para sua cópia de Xbox. Na primeira execução, o celular prepara o código do jogo."),
        CHOOSE_IMAGE("Выбрать ISO / XISO", "Choose ISO / XISO",
                "Pilih ISO / XISO",
                "Elegir ISO / XISO",
                "Escolher ISO / XISO"),
        IMAGE_IMPORTING("Переношу образ в THXC/THUG2…", "Moving image into THXC/THUG2…",
                "Memindahkan image ke THXC/THUG2…",
                "Moviendo imagen a THXC/THUG2…",
                "Movendo imagem para THXC/THUG2…"),
        IMAGE_PROGRESS("Переношу образ · %d%%", "Moving image · %d%%",
                "Memindahkan image · %d%%",
                "Moviendo imagen · %d%%",
                "Movendo imagem · %d%%"),
        IMAGE_IMPORTED("Выбран образ: %s", "Selected image: %s",
                "Image terpilih · %s",
                "Imagen elegida · %s",
                "Imagem selecionada · %s"),
        IMAGE_COPIED("Скопировано в THUG2: %s. Файловый провайдер не разрешил удалить оригинал.", "Copied to THUG2: %s. The file provider did not allow deleting the original.",
                "Disalin ke THUG2 · %s. Penyedia berkas menolak penghapusan berkas asli.",
                "Copia en THUG2 · %s. El proveedor de archivos no permitió borrar el original.",
                "Cópia em THUG2 · %s. O provedor de arquivos não permitiu excluir o original."),
        IMAGE_EXTENSION("Выбери файл с расширением .iso или .xiso.", "Choose a file ending in .iso or .xiso.",
                "Pilih berkas .iso atau .xiso.",
                "Elige un archivo .iso o .xiso.",
                "Escolha um arquivo .iso ou .xiso."),
        IMAGE_NO_SPACE("Недостаточно места в памяти для переноса образа.", "Not enough storage to copy the image.",
                "Ruang penyimpanan tidak cukup untuk menyalin image.",
                "No hay espacio para copiar la imagen.",
                "Não há espaço para copiar a imagem."),
        IMAGE_IMPORT_ERROR("Не удалось перенести образ.", "Could not move the image.",
                "Gagal memindahkan image.",
                "No se pudo mover la imagen.",
                "Não foi possível mover a imagem."),
        IMAGE_HINT("Выбери .iso или .xiso. Лаунчер перенесёт образ в папку THXC/THUG2.", "Choose a .iso or .xiso. The launcher will move it to THXC/THUG2.",
                "Pilih .iso atau .xiso untuk dipindahkan ke THXC/THUG2.",
                "Elige un archivo .iso o .xiso para moverlo a THXC/THUG2.",
                "Escolha um arquivo .iso ou .xiso para mover para THXC/THUG2."),
        BAD_IMAGE("Не удалось прочитать образ Xbox. Проверь, что образ полный.", "Could not read the Xbox image. Check that the copy is complete.",
                "Gagal membaca image Xbox. Pastikan salinan lengkap.",
                "No se pudo leer la imagen de Xbox. Comprueba que esté completa.",
                "Não foi possível ler a imagem do Xbox. Verifique se a cópia está completa."),
        WRONG_IMAGE("В образе другая версия игры.", "The image contains a different game release.",
                "Image berisi versi game lain.",
                "La imagen contiene otra versión del juego.",
                "A imagem contém outra versão do jogo."),
        IMAGE_READY("образ подходит", "image compatible",
                "image kompatibel",
                "imagen compatible",
                "imagem compatível"),
        OPEN_FOLDER("Открыть папку THUG2", "Open THUG2 folder",
                "Buka folder THUG2",
                "Abrir carpeta THUG2",
                "Abrir pasta THUG2"),
        NEEDS_FILE_ACCESS("нужен доступ", "needs access",
                "perlu akses",
                "requiere acceso",
                "precisa de acesso"),
        GRANT_ACCESS("Разрешить доступ", "Allow file access",
                "Izinkan akses berkas",
                "Permitir acceso a archivos",
                "Permitir acesso aos arquivos"),
        MISSING("не найдено", "missing",
                "tidak ditemukan",
                "ausente",
                "ausente"),
        FOUND("папка найдена", "folder found",
                "folder ditemukan",
                "carpeta encontrada",
                "pasta encontrada"),
        CHECKING("проверяю", "checking",
                "memeriksa",
                "comprobando",
                "verificando"),
        COMPATIBLE("подходит", "compatible",
                "kompatibel",
                "compatible",
                "compatível"),
        WRONG_VERSION("другая версия", "different release",
                "versi berbeda",
                "otra versión",
                "outra versão"),
        UNREADABLE("нет доступа к файлу", "unreadable",
                "tidak terbaca",
                "ilegible",
                "ilegível"),
        NO_FILE_MANAGER("Не удалось открыть файловый менеджер.", "Could not open the file manager.",
                "Gagal membuka pengelola berkas.",
                "No se pudo abrir el gestor de archivos.",
                "Não foi possível abrir o gerenciador de arquivos."),
        DARK_BACKGROUND("Тёмно-серый", "Dark grey", "Abu-abu gelap", "Gris oscuro", "Cinza escuro"),
        CLASSIC("Скейт-коллаж", "Skate collage",
                "Kolase skate",
                "Collage de skate",
                "Colagem de skate"),
        BOSTON("Бостон", "Boston"),
        BARCELONA("Барселона", "Barcelona"),
        BERLIN("Берлин", "Berlin",
                "Berlin",
                "Berlín",
                "Berlim"),
        GRAFFITI("Неоновое граффити", "Neon graffiti",
                "Grafiti neon",
                "Grafiti de neón",
                "Grafite neon"),
        TEAM_STICKERS("Стикеры Team Hawk и Team Bam", "Team Hawk & Team Bam stickers",
                "Stiker Team Hawk & Team Bam",
                "Pegatinas de Team Hawk y Team Bam",
                "Adesivos Team Hawk e Team Bam"),
        TONY_HAWK("Тони Хоук", "Tony Hawk"),
        BAM_RODNEY("Бэм Марджера и Родни Маллен", "Bam Margera & Rodney Mullen"),
        SELECTED("Выбрано", "Selected",
                "Dipilih",
                "Seleccionado",
                "Selecionado"),
        CONTROLS("Профиль управления", "Control profile",
                "Profil kontrol",
                "Perfil de controles",
                "Perfil de controles"),
        AUTO("Авто", "Automatic",
                "Otomatis",
                "Automático",
                "Automático"),
        SCREEN("Экранные кнопки", "Screen buttons",
                "Tombol layar",
                "Botones en pantalla",
                "Botões na tela"),
        GAMEPAD("Геймпад", "Gamepad",
                "Kontroler",
                "Mando",
                "Controle"),
        PAD_HINT("Меню на геймпаде — Guide или Start + Select.", "Open the menu with Guide or Start + Select.",
                "Buka menu dengan Guide atau Start + Select.",
                "Abre el menú con Guide o Start + Select.",
                "Abra o menu com Guide ou Start + Select."),
        TRANSFER("Перенос управления", "Transfer controls",
                "Transfer kontrol",
                "Transferir controles",
                "Transferir controles"),
        AUTOSAVE("Автосохранение", "Autosave",
                "Simpan otomatis", "Autoguardado", "Salvamento automático"),
        AUTOSAVE_EXPERIMENTAL("Экспериментальная функция", "Experimental feature",
                "Fitur eksperimental", "Función experimental", "Recurso experimental"),
        AUTOSAVE_ON("Включено", "On",
                "Aktif", "Activado", "Ativado"),
        AUTOSAVE_OFF("Выключено", "Off",
                "Nonaktif", "Desactivado", "Desativado"),
        AUTOSAVE_UNAVAILABLE("Пока недоступно для этой игры", "Not available for this game yet",
                "Belum tersedia untuk game ini", "Aún no disponible para este juego",
                "Ainda não disponível para este jogo"),
        THAW_AUTOSAVE_HINT("После запуска загрузи Android Auto A или B в режиме Story до входа на уровень.",
                "Load Android Auto A or B in Story before entering a level.",
                "Muat Android Auto A atau B di Story sebelum memasuki level.",
                "Carga Android Auto A o B en Story antes de entrar al nivel.",
                "Carregue Android Auto A ou B em Story antes de entrar na fase."),
        THPS3_AUTOSAVE_HINT("После перезапуска игры загружай Android Auto A или B в Settings → More из главного меню до входа в карьеру.",
                "After restarting the game, load Android Auto A or B from Settings → More at the main menu before entering Career.",
                "Setelah memulai ulang game, muat Android Auto A atau B di Settings → Lainnya dari menu utama sebelum masuk Karier.",
                "Tras reiniciar el juego, carga Android Auto A o B en Settings → Más desde el menú principal antes de entrar en Carrera.",
                "Após reiniciar o jogo, carregue Android Auto A ou B em Settings → Mais no menu principal antes de entrar na Carreira."),
        AUTOSAVE_HINT("Изменение вступит в силу при следующем запуске игры. Автосохранения появятся в Load Game как Android Auto A или B.",
                "Applies the next time you start the game. Autosaves appear in Load Game as Android Auto A or B.",
                "Berlaku saat game dibuka lagi. Simpanan otomatis muncul di Load Game sebagai Android Auto A atau B.",
                "Se aplica al volver a iniciar el juego. Los autoguardados aparecen en Cargar partida como Android Auto A o B.",
                "Aplica-se ao iniciar o jogo novamente. Os salvamentos automáticos aparecem em Carregar jogo como Android Auto A ou B."),
        AUTOSAVE_RUNNING("Сначала выйди из игры в лаунчер.", "Exit the game to the launcher first.",
                "Keluar dari game ke peluncur terlebih dahulu.", "Primero sal del juego al lanzador.",
                "Saia do jogo para o inicializador primeiro."),
        AUTOSAVE_SAVE_ERROR("Не удалось сохранить настройку автосохранения.", "Could not save the autosave setting.",
                "Gagal menyimpan pengaturan simpan otomatis.", "No se pudo guardar el ajuste de autoguardado.",
                "Não foi possível salvar a configuração de salvamento automático."),
        AUTOSAVE_READ_ERROR("Не удалось прочитать настройку автосохранения.", "Could not read the autosave setting.",
                "Gagal membaca pengaturan simpan otomatis.", "No se pudo leer el ajuste de autoguardado.",
                "Não foi possível ler a configuração de salvamento automático."),
        LOAD_FROM("Загрузить из другой игры", "Load from another game",
                "Muat dari game lain",
                "Cargar de otro juego",
                "Carregar de outro jogo"),
        NEED_LAYOUT("Сначала сохрани раскладку в %s.", "Save a layout in %s first.",
                "Simpan tata letak di %s terlebih dahulu.", "Primero guarda los controles en %s.",
                "Primeiro salve os controles em %s."),
        COPY_ALL("Копировать во все другие игры", "Copy to all other games",
                "Salin ke semua game lain", "Copiar a todos los demás juegos", "Copiar para todos os outros jogos"),
        REPLACE_ALL("При следующем запуске каждой игры её раскладка будет заменена.", "Each game’s layout will be replaced the next time it starts.",
                "Tata letak setiap game akan diganti saat game tersebut dijalankan lagi.",
                "Los controles de cada juego se reemplazarán al volver a iniciarlo.",
                "Os controles de cada jogo serão substituídos na próxima execução."),
        CANCEL("Отмена", "Cancel", "Batal", "Cancelar", "Cancelar"),
        COPY_TO("Копировать в другую игру", "Copy to another game",
                "Salin ke game lain",
                "Copiar a otro juego",
                "Copiar para outro jogo"),
        REPLACE_LAYOUT("Раскладка игры %s будет заменена при следующем запуске.", "The controls in %s will be replaced on its next launch.",
                "Kontrol %s akan diganti saat game dijalankan lagi.",
                "Los controles de %s se reemplazarán al iniciar el juego de nuevo.",
                "Os controles de %s serão substituídos na próxima execução."),
        COPY("Копировать", "Copy",
                "Salin",
                "Copiar",
                "Copiar"),
        COPIED("Раскладка скопирована", "Controls copied",
                "Kontrol disalin",
                "Controles copiados",
                "Controles copiados"),
        COPY_ERROR("Не удалось скопировать раскладку", "Could not copy controls",
                "Gagal menyalin kontrol",
                "No se pudieron copiar los controles",
                "Não foi possível copiar os controles"),
        CREDIT_FORK("Android-версия · konfi1337. Форк Android-порта THPS4 от UnknuwProjects.", "Android edition · konfi1337. Forked from the THPS4 Android port by UnknuwProjects.",
                "Versi Android · konfi1337. Berdasarkan port Android THPS4 dari UnknuwProjects.",
                "Edición Android · konfi1337. Basada en el port de THPS4 para Android de UnknuwProjects.",
                "Edição Android · konfi1337. Baseada no port de THPS4 para Android de UnknuwProjects."),
        CREDIT_ORIGINAL("Оригинальная игра · Neversoft. Среда XboxXBE-Recomp · TGP482.", "Original game · Neversoft. XboxXBE-Recomp runtime · TGP482.",
                "Game asli · Neversoft. Runtime XboxXBE-Recomp · TGP482.",
                "Juego original · Neversoft. Entorno XboxXBE-Recomp · TGP482.",
                "Jogo original · Neversoft. Ambiente XboxXBE-Recomp · TGP482."),
        PLAY("Запустить", "Play",
                "Main",
                "Jugar",
                "Jogar"),
        LANGUAGE("Язык лаунчера", "Launcher language",
                "Bahasa peluncur",
                "Idioma del lanzador",
                "Idioma do inicializador"),
        UPSTREAM("Порт THPS4 ↗", "THPS4 port ↗",
                "Port THPS4 ↗",
                "Port de THPS4 ↗",
                "Port de THPS4 ↗"),
        STORAGE("Разреши доступ к файлам и снова нажми «Запустить».", "Allow file access, then tap Play again.",
                "Izinkan akses berkas, lalu ketuk Main lagi.",
                "Permite el acceso a archivos y pulsa Jugar otra vez.",
                "Permita o acesso aos arquivos e toque em Jogar novamente."),
        MISSING_FILES("Скопируй default.xbe и папку data в THXC/THUG2 во внутренней памяти.", "Copy default.xbe and the data folder into THXC/THUG2 on internal storage.",
                "Salin default.xbe dan folder data ke THXC/THUG2 di penyimpanan internal.",
                "Copia default.xbe y la carpeta data a THXC/THUG2 en el almacenamiento interno.",
                "Copie default.xbe e a pasta data para THXC/THUG2 no armazenamento interno."),
        UNSUPPORTED_XBE("Этот default.xbe отличается от проверенной версии THUG2.", "This default.xbe differs from the supported THUG2 release.",
                "Versi default.xbe ini tidak didukung oleh THUG2.",
                "Este default.xbe difiere de la versión compatible de THUG2.",
                "Este default.xbe difere da versão compatível de THUG2."),
        FAILED("Ошибка запуска. %s", "Could not start the game. %s",
                "Game gagal dimulai. %s",
                "No se pudo iniciar el juego. %s",
                "Não foi possível iniciar o jogo. %s"),
        NO_BROWSER("Не удалось открыть ссылку.", "Could not open the link.",
                "Gagal membuka tautan.",
                "No se pudo abrir el enlace.",
                "Não foi possível abrir o link."),
        COMPILER_BUSY("Компиляция уже выполняется.", "Compilation is already running.",
                "Kompilasi sedang berlangsung.",
                "Ya hay una compilación en curso.",
                "Compilação em andamento."),
        FREE_SPACE("Для компиляции освободи минимум 512 МБ.", "Free at least 512 MB to compile the game.",
                "Kosongkan minimal 512 MB untuk kompilasi.",
                "Libera al menos 512 MB para compilar.",
                "Libere pelo menos 512 MB para compilar."),
        TRANSLATE("Перевожу Xbox-код…", "Translating Xbox code…",
                "Menerjemahkan kode Xbox…",
                "Traduciendo código Xbox…",
                "Traduzindo código Xbox…"),
        COMPILE("Сборка ARM64 · %1$d / %2$d", "Building ARM64 · %1$d / %2$d",
                "Mengompilasi ARM64 · %1$d / %2$d",
                "Compilando ARM64 · %1$d / %2$d",
                "Compilando ARM64 · %1$d / %2$d"),
        LINK("Собираю библиотеку для ARM64…", "Linking the ARM64 library…",
                "Menautkan pustaka ARM64…",
                "Enlazando biblioteca ARM64…",
                "Vinculando biblioteca ARM64…"),
        STARTING("Запускаю игру…", "Starting game…",
                "Memulai game…",
                "Iniciando juego…",
                "Iniciando jogo…");

        final String en;
        final String[] translations;

        // Proper names and platform brands are shared across languages.
        Message(String ru, String en) { this(ru, en, en, en, en); }

        Message(String ru, String en, String id, String es, String pt) {
            this.en = en;
            translations = new String[]{en, ru, id, es, pt};
        }
    }

    private static final class LaunchIssue extends IOException {
        final Message message;
        final Object[] args;

        LaunchIssue(Message message, Object... args) {
            super(message.en);
            this.message = message;
            this.args = args;
        }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        waitingForAccess = state != null && state.getBoolean("waitingForAccess");
        launcherPreferences = getSharedPreferences("launcher", MODE_PRIVATE);
        language = Language.restore(launcherPreferences.getString(PREF_LANGUAGE, "en"));
        game = GameTitle.restore(launcherPreferences.getString(PREF_GAME, ""));
        theme = restoreTheme();
        if (hasStorage()) prepareStorage();
        landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        preset = Preset.restore(launcherPreferences);
        renderScale = launcherPreferences.getInt("renderScale", 0);
        if (Arrays.stream(RENDER_SCALES).noneMatch(value -> value == renderScale)) renderScale = 0;
        motionSpeed = launcherPreferences.getInt(PREF_MOTION_SPEED, 100);
        if (Arrays.stream(MOTION_SPEEDS).noneMatch(value -> value == motionSpeed)) motionSpeed = 100;
        if (state != null) {
            pendingSlot = state.getString("pendingSlot");
            String saved = state.getString("sectionName");
            if (saved != null) section = Section.valueOf(saved);
        }

        FrameLayout surface = new FrameLayout(this);
        surface.setBackgroundColor(INK);
        addBackdrop(surface);

        shell = column();
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                var bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        surface.addView(shell, new FrameLayout.LayoutParams(-1, -1));

        body = new ScrollView(this);
        body.setFillViewport(true);
        body.addOnLayoutChangeListener((view, left, top, right, bottom, ol, ot, or, ob) -> {
            int width = Math.round((right - left) / getResources().getDisplayMetrics().density);
            if (width <= 0 || safeWidth == width) return;
            safeWidth = width;
            if (landscape) body.post(() -> {
                if (!isDestroyed() && landscape && width == safeWidth) refreshCurrentPage();
            });
        });
        body.setVerticalScrollBarEnabled(false);
        shell.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        status = new TextView(this);
        status.setTextColor(PAPER);
        status.setTextSize(14);
        status.setGravity(Gravity.CENTER);
        status.setTextIsSelectable(true);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        status.setPadding(dp(12), dp(8), dp(12), dp(8));
        status.setBackground(glass());
        LinearLayout.LayoutParams statusPosition = new LinearLayout.LayoutParams(-1, -2);
        statusPosition.setMargins(dp(16), 0, dp(16), dp(6));
        shell.addView(status, statusPosition);

        addDock(shell);

        setContentView(surface);
        shell.requestApplyInsets();
        showSection(section, 0, state == null);
        if (state == null) shell.post(() -> {
            if (!isDestroyed() && !isFinishing()) welcome();
        });
        renderStatus();
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        boolean nowLandscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
        if (nowLandscape == landscape) return;
        safeWidth = 0;
        landscape = nowLandscape;
        if (activeSheet != null) {
            var window = activeSheet.getWindow();
            window.setGravity(landscape ? Gravity.CENTER : Gravity.BOTTOM);
            window.setLayout(Math.min(dp(448), getResources().getDisplayMetrics().widthPixels - dp(28)),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
        updateDockSize();
        showSection(section, 0, false);
        shell.requestApplyInsets();
    }

    @Override protected void onResume() {
        super.onResume();
        if (waitingForAccess && hasStorage()) {
            waitingForAccess = false;
            shell.post(this::chooseImages);
        }
        refreshSummary();
        if (hasStorage()) prepareStorage();
        if (section == Section.HOME && xbeStatus != null) refreshFileStatus();
        if (section == Section.MODS && modList != null) refreshMods();
        if (section == Section.THEMES && touchThemeButton != null) refreshTouchTheme();
        if (section == Section.QUICK && autosaveButton != null) refreshAutosaveButton();
    }

    @Override protected void onDestroy() {
        if (activeSheet != null) activeSheet.dismiss();
        super.onDestroy();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("waitingForAccess", waitingForAccess);
        state.putString("pendingSlot", pendingSlot);
        state.putString("sectionName", section.name());
        super.onSaveInstanceState(state);
    }

    private final class NavTab extends LinearLayout {
        final ImageView icon;
        final TextView label;

        NavTab(Section tab) {
            super(LauncherActivity.this);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER);
            setFocusable(true);
            setOnClickListener(v -> showSection(tab));
            icon = new ImageView(LauncherActivity.this);
            icon.setImageResource(tab.icon);
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            addView(icon, new LayoutParams(dp(23), dp(23)));
            label = label("", 13, PAPER);
            label.setTypeface(Typeface.DEFAULT_BOLD);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams position = new LayoutParams(-2, -2);
            position.setMarginStart(dp(6));
            addView(label, position);
        }

        @Override public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }
    }

    private void addDock(LinearLayout shell) {
        dock = new WidthLimitedColumn();
        dock.setOrientation(LinearLayout.HORIZONTAL);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dockPill = new LinearLayout(this);
        dockPill.setGravity(Gravity.CENTER_VERTICAL);
        dockPill.setPadding(dp(4), dp(4), dp(4), dp(4));
        dockPill.setElevation(dp(4));
        dockPill.setBackground(surface(0xFA1B1918, 30, 0xFF766550));
        for (Section tab : new Section[]{Section.HOME, Section.THEMES, Section.MODS}) {
            NavTab item = new NavTab(tab);
            tabs[tab.ordinal()] = item;
            dockPill.addView(item, new LinearLayout.LayoutParams(0, dp(50), 1));
        }
        dock.addView(dockPill, new LinearLayout.LayoutParams(0, dp(58), 1));

        quickButton = new ImageButton(this);
        quickButton.setImageResource(Section.QUICK.icon);
        quickButton.setScaleType(ImageView.ScaleType.CENTER);
        quickButton.setElevation(dp(4));
        quickButton.setOnClickListener(v -> showSection(Section.QUICK));
        LinearLayout.LayoutParams gear = new LinearLayout.LayoutParams(dp(58), dp(58));
        gear.setMarginStart(dp(9));
        dock.addView(quickButton, gear);
        LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(-1, -2);
        position.gravity = Gravity.CENTER_HORIZONTAL;
        shell.addView(dock, position);
        updateDockSize();
    }

    private void updateDockSize() {
        int height = dp(landscape ? 54 : 58);
        dockPill.getLayoutParams().height = height;
        quickButton.getLayoutParams().height = height;
        quickButton.getLayoutParams().width = height;
        int inset = dp(landscape ? 3 : 4);
        dockPill.setPadding(inset, inset, inset, inset);
        for (NavTab tab : tabs) if (tab != null) tab.getLayoutParams().height = height - 2 * inset;
        dock.setPadding(dp(13), dp(landscape ? 2 : 7), dp(13), dp(landscape ? 5 : 9));
    }

    private final class WidthLimitedColumn extends LinearLayout {
        WidthLimitedColumn() {
            super(LauncherActivity.this);
            setOrientation(VERTICAL);
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int limit = this == dock ? 680 : LauncherGrid.MAX_WIDTH;
            if (landscape && MeasureSpec.getSize(widthSpec) > dp(limit)) {
                widthSpec = MeasureSpec.makeMeasureSpec(dp(limit), MeasureSpec.EXACTLY);
            }
            super.onMeasure(widthSpec, heightSpec);
        }
    }

    private void updateDock() {
        for (int i = 0; i < tabs.length; ++i) {
            Section tab = Section.values()[i];
            NavTab item = tabs[i];
            boolean active = tab == section;
            String name = text(tab.label);
            item.setContentDescription(name);
            item.setTooltipText(name);
            item.setSelected(active);
            item.label.setText(name);
            item.label.setTextColor(INK);
            item.label.setVisibility(active ? View.VISIBLE : View.GONE);
            item.icon.setColorFilter(active ? INK : PAPER);
            int tint = active ? accent : Color.TRANSPARENT;
            item.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(active ? 0x29000000 : ripple().getDefaultColor()),
                    surface(tint, 25, Color.TRANSPARENT), surface(Color.WHITE, 25, Color.TRANSPARENT)));
            LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) item.getLayoutParams();
            size.weight = active ? 2.15f : 1f;
            item.setLayoutParams(size);
        }
        boolean active = section == Section.QUICK;
        quickButton.setSelected(active);
        quickButton.setContentDescription(text(Message.QUICK));
        quickButton.setTooltipText(text(Message.QUICK));
        quickButton.setColorFilter(active ? PAPER : INK);
        quickButton.setBackground(new RippleDrawable(ColorStateList.valueOf(0x36000000),
                surface(active ? 0xFF34302D : accent, 20, accent), null));
    }

    private int motionDuration(int atNormalSpeed) {
        return motionSpeed == 0 || !ValueAnimator.areAnimatorsEnabled()
                ? 0 : (atNormalSpeed * 100 + motionSpeed / 2) / motionSpeed;
    }

    private void showSection(Section next) {
        if (next == section) body.scrollTo(0, 0);
        else showSection(next, 0, true);
    }

    private void refreshCurrentPage() {
        showSection(section, body.getScrollY(), false);
    }

    private void showSection(Section next, int scroll, boolean animate) {
        int duration = animate ? motionDuration(245) : 0;
        int direction = Integer.compare(next.ordinal(), section.ordinal());
        section = next;
        start = null;
        touchThemeButton = null;
        autosaveButton = null;
        wallpaperButton = null;
        xbeStatus = null;
        storageNotice = null;
        dataStatus = null;
        accessButton = null;
        modList = null;
        importButton = null;
        if (duration > 0 && dockPill.isLaidOut())
            TransitionManager.beginDelayedTransition(dockPill, new ChangeBounds()
                    .addTarget(NavTab.class).setDuration(duration).setInterpolator(MOTION_EASE));
        updateDock();

        LinearLayout page = new WidthLimitedColumn();
        int side = dp(landscape ? 16 : 24);
        page.setPadding(side, dp(landscape ? 5 : 24), side, dp(landscape ? 6 : 20));
        View old = body.getChildAt(0);
        if (old != null) old.animate().cancel();
        body.removeAllViews();
        body.addView(page, new ScrollView.LayoutParams(-1, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        switch (section) {
            case HOME: showHome(page); break;
            case THEMES: showThemes(page); break;
            case QUICK: showQuickSettings(page); break;
            case MODS: showMods(page); break;
        }
        body.scrollTo(0, 0);
        if (scroll != 0) body.post(() -> {
            if (body.getChildAt(0) == page) body.scrollTo(0, scroll);
        });
        if (duration > 0) {
            page.setAlpha(0.55f);
            page.setTranslationX(dp(14) * direction);
            page.setTranslationY(direction == 0 ? dp(9) : 0);
            page.animate().alpha(1).translationX(0).translationY(0)
                    .setDuration(duration).setInterpolator(MOTION_EASE).start();
        }
    }

    private View titleLogo() {
        if (game.logo == null) {
            TextView wordmark = label(game.title, landscape ? 33 : 44, PAPER);
            wordmark.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
            wordmark.setGravity(Gravity.CENTER);
            wordmark.setShadowLayer(dp(4), 0, dp(2), Color.BLACK);
            wordmark.setAccessibilityHeading(true);
            return wordmark;
        }
        ImageView title = new ImageView(this);
        title.setImageBitmap(loadArtwork(game.logo, landscape && game != GameTitle.THAW ? 2 : 1));
        title.setScaleType(ImageView.ScaleType.FIT_CENTER);
        title.setAdjustViewBounds(true);
        title.setMaxHeight(dp(landscape ? (getResources().getConfiguration().screenHeightDp < 420 ? 92 : 126) : 148));
        title.setContentDescription(game.title);
        title.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        return title;
    }

    private int safeWidth;

    private int columns(int minimum, int maximum) {
        if (!landscape) return 1;
        Configuration config = getResources().getConfiguration();
        return LauncherGrid.columns(safeWidth > 0 ? safeWidth : config.screenWidthDp,
                config.fontScale, minimum, maximum);
    }

    private boolean wide() { return columns(248, 2) == 2; }

    private LinearLayout strip(LinearLayout parent, int margin) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.TOP);
        addRow(parent, row, dp(margin));
        return row;
    }

    private void cell(LinearLayout row, View child, float weight) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, weight);
        if (row.getChildCount() != 0) params.setMarginStart(dp(8));
        row.addView(child, params);
    }

    private LinearLayout[] lanes(LinearLayout parent, int count) {
        LinearLayout[] result = new LinearLayout[count];
        if (count == 1) result[0] = parent;
        else {
            LinearLayout strip = strip(parent, 0);
            for (int i = 0; i < count; i++) {
                result[i] = column();
                cell(strip, result[i], 1);
            }
        }
        return result;
    }

    private void themeTiles(LinearLayout page, Bitmap custom) {
        int preview = getResources().getConfiguration().screenHeightDp >= 480 ? 80 : 44;
        ThemeGrid grid = new ThemeGrid(this, dp(7), dp(preview));
        addRow(page, grid, dp(7));
        for (Theme choice : Theme.values()) {
            if (!choice.availableFor(game) || (choice == Theme.CUSTOM && custom == null)) continue;
            boolean selected = choice == theme;
            FrameLayout tile = new FrameLayout(this);
            tile.setBackground(surface(INK, 11, Color.TRANSPARENT));
            tile.setClipToOutline(true);
            tile.setForeground(new RippleDrawable(ripple(), surface(Color.TRANSPARENT, 11,
                    selected ? accent : 0x557A7773), null));
            tile.setSelected(selected);
            tile.setFocusable(true);
            tile.setContentDescription(text(choice.label) + (selected ? ", " + text(Message.SELECTED) : ""));
            ImageView image = new ImageView(this);
            image.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            image.setImageBitmap(choice == Theme.CUSTOM ? custom : loadTheme(choice, 4));
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            tile.addView(image, new FrameLayout.LayoutParams(-1, -1));
            TextView caption = label((selected ? "✓  " : "") + text(choice.label), 13, selected ? INK : PAPER);
            caption.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            caption.setTypeface(Typeface.DEFAULT_BOLD);
            caption.setGravity(Gravity.CENTER);
            caption.setPadding(dp(4), dp(4), dp(4), dp(4));
            caption.setBackgroundColor(selected ? accent : 0xDA141414);
            tile.setOnClickListener(v -> chooseBackground(choice));
            grid.addTile(tile, caption);
        }
    }

    private void chooseBackground(Theme choice) {
        if (theme == choice) return;
        Bitmap background = loadTheme(choice, 1);
        if (background == null) {
            Toast.makeText(this, text(Message.WALLPAPER_ERROR), Toast.LENGTH_SHORT).show();
            return;
        }
        launcherPreferences.edit().putString(game.themeKey, choice.asset).apply();
        selectTheme(choice, background);
    }

    private void showHome(LinearLayout page) {
        page.setGravity(Gravity.CENTER);
        TextView collectionTitle = label(getString(R.string.launcher_home_title), landscape ? 18 : 21, PAPER);
        collectionTitle.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        collectionTitle.setGravity(Gravity.CENTER);
        collectionTitle.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        collectionTitle.setAccessibilityHeading(true);
        LinearLayout.LayoutParams collectionPosition = new LinearLayout.LayoutParams(-1, -2);
        collectionPosition.bottomMargin = dp(landscape ? 8 : 13);


        boolean twoColumns = wide();
        LinearLayout launchPanel = page;
        LinearLayout panels = null;
        if (twoColumns) {
            panels = new LinearLayout(this);
            panels.setGravity(Gravity.CENTER_VERTICAL);
            page.addView(panels, new LinearLayout.LayoutParams(-1, -2));
            launchPanel = column();
            panels.addView(launchPanel, new LinearLayout.LayoutParams(0, -2, .85f));
        }

        launchPanel.addView(collectionTitle, collectionPosition);
        LinearLayout.LayoutParams titlePosition = new LinearLayout.LayoutParams(-1, -2);
        titlePosition.setMargins(dp(18), 0, dp(18), 0);
        launchPanel.addView(titleLogo(), titlePosition);

        FrameLayout play = new FrameLayout(this);
        play.setBackground(surface(INK, 17, accent));
        play.setClipToOutline(true);
        ImageView playArt = new ImageView(this);
        playArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        playArt.setImageBitmap(loadArtwork("launch_art.webp", 1));
        playArt.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        play.addView(playArt, new FrameLayout.LayoutParams(-1, -1));

        start = chip();
        start.setText(text(switch (game) {
            case THPS3 -> Message.THPS3_MENU;
            case THUG -> Message.THUG_PLAY;
            default -> Message.PLAY;
        }));
        start.setTextSize(21);
        start.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD_ITALIC));
        start.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{0xFFB7B0A5, PAPER}));
        start.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        start.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        start.setPadding(dp(20), 0, dp(20), 0);
        start.setEnabled(!compiling && !importing);
        int shadeColor = theme == Theme.CUSTOM ? LauncherWallpaper.mix(INK, accent, .13f) : INK;
        GradientDrawable shade = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{(shadeColor & 0xFFFFFF) | 0xF1000000, (shadeColor & 0xFFFFFF) | 0xC7000000,
                        (accent & 0xFFFFFF) | 0x17000000});
        shade.setCornerRadius(dp(17));
        GradientDrawable outline = surface(Color.TRANSPARENT, 17, accent);
        start.setBackground(new RippleDrawable(ripple(), new LayerDrawable(new Drawable[]{
                shade, outline}), surface(Color.WHITE, 17, Color.TRANSPARENT)));
        start.setOnClickListener(v -> startGame());
        play.addView(start, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout.LayoutParams playPosition = new LinearLayout.LayoutParams(-1, dp(landscape ? 54 : 76));
        playPosition.topMargin = dp(landscape ? 10 : 20);
        launchPanel.addView(play, playPosition);

        LinearLayout files = card();
        TextView titleFiles = label(text(Message.GAME_FILES), 16, PAPER);
        titleFiles.setTypeface(Typeface.DEFAULT_BOLD);
        files.addView(titleFiles);
        Button gameChoice = chip();
        gameChoice.setText(text(Message.GAME_TITLE) + " · " + game.name() + " ▾");
        gameChoice.setOnClickListener(v -> chooseGame());
        LinearLayout commands = null;
        if (twoColumns) {
            LinearLayout first = strip(files, 5);
            cell(first, gameChoice, 1);
            Button add = chip();
            add.setText(text(Message.ADD_GAMES));
            add.setEnabled(!compiling && !importing);
            add.setOnClickListener(v -> chooseImages());
            cell(first, add, 1);
            commands = strip(files, 5);
            Button image = chip();
            image.setText(text(Message.CHOOSE_IMAGE));
            image.setOnClickListener(v -> chooseGameImage());
            cell(commands, image, 1);
        } else {
            addRow(files, gameChoice, dp(8));
            actionButton(files, Message.ADD_GAMES, this::chooseImages);
            addImagePicker(files);
        }
        xbeStatus = label("", 14, PAPER);
        dataStatus = label("", 14, PAPER);
        xbeStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        dataStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        addRow(files, xbeStatus, dp(7));
        addRow(files, dataStatus, dp(4));
        storageNotice = label("", 13, PAPER);
        addRow(files, storageNotice, dp(7));
        accessButton = chip();
        accessButton.setText(text(Message.GRANT_ACCESS));
        accessButton.setOnClickListener(v -> allowStorage());
        addRow(files, accessButton, dp(10));
        Button open = chip();
        open.setText(text(switch (game) {
            case THUG2 -> Message.OPEN_FOLDER;
            case THPS4 -> Message.THPS4_OPEN_FOLDER;
            case THUG -> Message.THUG_OPEN_FOLDER;
            case THAW -> Message.THAW_OPEN_FOLDER;
            case THPS3 -> Message.THPS3_OPEN_FOLDER;
        }));
        open.setOnClickListener(v -> openGameFolder());
        if (twoColumns) cell(commands, open, 1);
        else addRow(files, open, dp(10));
        if (game == GameTitle.THPS4 && !twoColumns) addRow(files, label(text(Message.THPS4_HINT), 13, PAPER), dp(8));
        if (panels != null) {
            LinearLayout.LayoutParams position = new LinearLayout.LayoutParams(0, -2, 1);
            position.setMarginStart(dp(16));
            panels.addView(files, position);
        } else {
            addRow(page, files, dp(14));
        }
        refreshFileStatus();
    }

    private void addImagePicker(LinearLayout files) {
        Button image = chip();
        image.setText(text(Message.CHOOSE_IMAGE) + " · " + game.name());
        image.setOnClickListener(v -> chooseGameImage());
        addRow(files, image, dp(6));
    }

    private void chooseGame() {
        if (compiling || importing) return;
        GameTitle[] releaseOrder = {GameTitle.THPS3, GameTitle.THPS4, GameTitle.THUG,
                GameTitle.THUG2, GameTitle.THAW};
        choose(Message.GAME_TITLE, releaseOrder, game, value -> value.title, selected -> {
            if (selected == game) return;
            game = selected;
            launcherPreferences.edit().putString(PREF_GAME, game.name()).apply();
            update(null);
            theme = restoreTheme();
            applySelectedTheme(true);
            status.setBackground(glass());
            refreshCurrentPage();
        });
    }

    private Theme restoreTheme() {
        return Theme.restore(launcherPreferences.getString(game.themeKey, ""), game);
    }

    private void showThemes(LinearLayout page) {
        boolean tiles = wide();
        LinearLayout top = tiles ? strip(page, 0) : page;
        if (tiles) {
            top.setGravity(Gravity.CENTER_VERTICAL);
            TextView title = label(text(Message.THEMES), 21, PAPER);
            title.setTypeface(Typeface.DEFAULT_BOLD);
            title.setAccessibilityHeading(true);
            cell(top, title, .55f);
        } else heading(page, Message.THEMES);
        touchThemeButton = chip();
        refreshTouchTheme();
        touchThemeButton.setOnClickListener(v -> chooseTouchTheme());
        if (tiles) cell(top, touchThemeButton, 1.25f);
        else {
            LinearLayout controls = card();
            controls.addView(label(text(Message.TOUCH_THEME), 16, PAPER));
            addRow(controls, touchThemeButton, dp(8));
            addRow(page, controls, dp(12));
            TextView appearance = label(text(Message.LAUNCHER_THEMES), 16, PAPER);
            appearance.setTypeface(Typeface.DEFAULT_BOLD);
            addRow(page, appearance, dp(18));
        }
        Bitmap savedWallpaper = loadTheme(Theme.CUSTOM, 4);
        wallpaperButton = chip();
        wallpaperButton.setText(text(importingWallpaper ? Message.WALLPAPER_LOADING
                : savedWallpaper == null ? Message.PICK_WALLPAPER : Message.REPLACE_WALLPAPER));
        wallpaperButton.setEnabled(!importingWallpaper);
        wallpaperButton.setOnClickListener(v -> chooseWallpaper());
        if (tiles) cell(top, wallpaperButton, 1);
        else addRow(page, wallpaperButton, dp(9));
        if (landscape) {
            themeTiles(page, savedWallpaper);
            return;
        }
        for (Theme choice : Theme.values()) {
            if (!choice.availableFor(game)) continue;
            Bitmap previewImage = choice == Theme.CUSTOM ? savedWallpaper : loadTheme(choice, 2);
            if (previewImage == null && choice == Theme.CUSTOM) continue;
            final boolean selected = choice == theme;
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(8), dp(8), dp(12), dp(8));
            row.setBackground(selectableCard(selected));
            row.setFocusable(true);
            row.setSelected(selected);
            row.setContentDescription(text(choice.label) + (selected ? ", " + text(Message.SELECTED) : ""));

            ImageView preview = new ImageView(this);
            preview.setImageBitmap(previewImage);
            preview.setScaleType(ImageView.ScaleType.CENTER_CROP);
            preview.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            GradientDrawable previewShape = new GradientDrawable();
            previewShape.setCornerRadius(dp(7));
            preview.setBackground(previewShape);
            preview.setClipToOutline(true);
            row.addView(preview, new LinearLayout.LayoutParams(dp(104), dp(75)));

            LinearLayout details = column();
            details.setPadding(dp(12), 0, 0, 0);
            details.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            TextView name = label(text(choice.label), 17, selected ? accent : PAPER);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            details.addView(name);
            if (selected) details.addView(label(text(Message.SELECTED), 13, PAPER));
            row.addView(details, new LinearLayout.LayoutParams(0, -2, 1));
            row.setOnClickListener(v -> chooseBackground(choice));
            addRow(page, row, dp(9));
        }
    }

    private void chooseWallpaper() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("image/*");
        try {
            startActivityForResult(picker, IMPORT_WALLPAPER);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, text(Message.NO_FILE_MANAGER), Toast.LENGTH_SHORT).show();
        }
    }

    private void importWallpaper(Uri source) {
        if (importingWallpaper) return;
        importingWallpaper = true;
        final GameTitle wallpaperGame = game;
        if (wallpaperButton != null) {
            wallpaperButton.setText(text(Message.WALLPAPER_LOADING));
            wallpaperButton.setEnabled(false);
        }
        new Thread(() -> {
            try {
                Bitmap wallpaper = LauncherWallpaper.importImage(getContentResolver(), source, getFilesDir());
                launcherPreferences.edit().putString(wallpaperGame.themeKey, Theme.CUSTOM.asset).apply();
                runOnUiThread(() -> {
                    importingWallpaper = false;
                    if (isDestroyed()) return;
                    if (game == wallpaperGame || theme == Theme.CUSTOM) selectTheme(Theme.CUSTOM, wallpaper);
                    else if (section == Section.THEMES) refreshCurrentPage();
                });
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("THUG2", "Wallpaper import failed", e);
                runOnUiThread(() -> {
                    importingWallpaper = false;
                    if (isDestroyed()) return;
                    if (section == Section.THEMES) refreshCurrentPage();
                    Toast.makeText(this, text(Message.WALLPAPER_ERROR), Toast.LENGTH_SHORT).show();
                });
            }
        }, "thug2-wallpaper-import").start();
    }

    private void selectTheme(Theme choice, Bitmap background) {
        theme = choice;
        applyTheme(background, true);
        status.setBackground(glass());
        refreshCurrentPage();
    }

    private int selectedTouchTheme() {
        int selected = GameTouchTheme.read(this, game.name());
        return selected < 0 && game == GameTitle.THUG2 ? readTouchTheme(launcherPreferences) : selected;
    }

    private void refreshTouchTheme() {
        int selected = selectedTouchTheme();
        Message name = selected < 0 ? Message.FOLLOW_GAME : TouchTheme.values()[selected].label;
        touchThemeButton.setText((wide() ? text(Message.TOUCH_THEME) + " · " : "") + text(name) + " ▾");
        touchThemeButton.setContentDescription(text(Message.TOUCH_THEME) + ", " + text(name));
    }

    private void chooseTouchTheme() {
        int selected = selectedTouchTheme();
        TouchTheme[] themes = TouchTheme.values();
        choose(Message.TOUCH_THEME, themes, selected < 0 ? null : themes[selected],
                value -> text(value.label), choice -> {
            int theme = choice.ordinal();
            if (!GameTouchTheme.write(this, game.name(), theme)) {
                update(Message.TOUCH_THEME_SAVE_ERROR);
                return;
            }
            if (game == GameTitle.THUG2) writeTouchTheme(launcherPreferences, theme);
            refreshTouchTheme();
        });
    }

    private void showQuickSettings(LinearLayout page) {
        heading(page, Message.QUICK);
        Button languages = chip();
        languages.setText(text(Message.LANGUAGE) + " · " + language.title + " ▾");
        languages.setOnClickListener(v -> showLanguages());
        if (wide()) {
            int n = columns(216, 3);
            LinearLayout[] cols = lanes(page, n);
            addRow(cols[0], languages, dp(8));
            addControlPresets(cols[0]);
            addResolution(cols[0]);
            addMotionSetting(cols[0]);
            addSaveBackups(cols[1]);
            addAutosaveSetting(cols[n == 2 ? 0 : 1]);
            addControlTransfers(cols[n-1]);
            addPreferencesCard(cols[n == 2 ? 0 : n-1]);
            addCredits(cols[n == 2 ? 1 : 0]);
            return;
        }
        addRow(page, languages, dp(12));
        addControlPresets(page);
        addResolution(page);
        addAutosaveSetting(page);
        addSaveBackups(page);
        addMotionSetting(page);
        addControlTransfers(page);
        addPreferencesCard(page);
        addCredits(page);
    }

    private static final int EXPORT_SLOT = 320, EXPORT_LOG = 330;
    private static final long COMPILE_SPACE = 512L * 1024 * 1024;
    private String pendingSlot;
    private TextView playSummary;

    private String sizeText(long bytes) {
        return android.text.format.Formatter.formatFileSize(this, bytes);
    }

    private String dateText(long time) {
        return time == 0 ? "—" : java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new java.util.Date(time));
    }

    private String durationText(long millis) {
        long seconds = millis / 1000;
        return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60);
    }

    private void refreshSummary() {
        if (playSummary == null) return;
        PlayTime.Stats stats = PlayTime.read(this, game.name());
        playSummary.setText(text(Message.PLAY_STATS, durationText(stats.total()), durationText(stats.session()),
                dateText(stats.launched())) + "\n" + text(Message.STORAGE_STATS,
                sizeText(getFilesDir().getUsableSpace()), sizeText(COMPILE_SPACE)));
    }

    private void actionButton(LinearLayout card, Message message, Runnable action) {
        Button button = chip();
        button.setText(text(message));
        button.setEnabled(!compiling && !importing);
        button.setOnClickListener(v -> action.run());
        addRow(card, button, dp(6));
    }

    private interface FileJob { Runnable run() throws IOException; }

    private void fileJob(GameTitle title, boolean logs, FileJob job) {
        if (title != GameTitle.THPS3 && !allowStorage()) return;
        if (!logs && gameProcessRunning(title)) {
            update(Message.AUTOSAVE_RUNNING);
            return;
        }
        fileJob(title, logs ? Message.LOG_ERROR : Message.SAVE_ERROR, job);
    }

    private void fileJob(GameTitle title, Message failure, FileJob job) {
        if (importing || compiling) return;
        importing = true;
        new Thread(() -> {
            Runnable done;
            try {
                done = job.run();
            } catch (IOException | RuntimeException | LinkageError error) {
                android.util.Log.w("THXC", "File operation failed", error);
                done = () -> update(failure);
            }
            Runnable callback = done;
            runOnUiThread(() -> {
                importing = false;
                if (isDestroyed() || isFinishing()) return;
                if (body != null) refreshCurrentPage();
                callback.run();
            });
        }, "thxc-files").start();
    }

    private String slotLabel(SaveArchive.Slot slot) {
        return slot.name() + (slot.name().equals(slot.id()) ? "" : " · " + slot.id())
                + "\n" + dateText(slot.modified()) + " · " + sizeText(slot.size());
    }

    private void manageSlots(GameTitle title) {
        fileJob(title, false, () -> {
            Path hdd = saveHdd(title);
            var slots = SaveArchive.slots(hdd, title.name());
            var backups = SaveArchive.backups(hdd, title.name());
            return () -> {
                ChoiceSheet sheet = new ChoiceSheet(text(Message.MANAGE) + " · " + title.name());
                if (slots.isEmpty()) sheet.note(text(Message.EMPTY_SLOTS), PAPER);
                for (var slot : slots) sheet.row(slotLabel(slot), false, () -> {
                    ChoiceSheet actions = new ChoiceSheet(slot.name());
                    actions.row(text(Message.SAVE_EXPORT), false, () -> {
                        if (game == title) chooseSaveArchive(false, slot.id());
                    });
                    actions.row(text(Message.REMOVE_SLOT), false, () -> {
                        ChoiceSheet confirm = new ChoiceSheet(text(Message.REMOVE_SLOT));
                        confirm.note(slotLabel(slot) + "\n" + text(Message.BACKUP_HINT), PAPER);
                        confirm.row(text(Message.CANCEL), true, () -> {});
                        confirm.row(text(Message.REMOVE_SLOT), false, () -> fileJob(title, false, () -> {
                            SaveArchive.backupAndRemove(hdd, title.name(), slot);
                            return () -> manageSlots(title);
                        }));
                        confirm.show();
                    });
                    actions.show();
                });
                if (!backups.isEmpty()) sheet.note(text(Message.RESTORE_SLOT), accent);
                for (var backup : backups) sheet.row(backup.id() + " · " + dateText(backup.modified()), false, () -> {
                    ChoiceSheet confirm = new ChoiceSheet(text(Message.RESTORE_SLOT));
                    confirm.note(backup.id() + " · " + dateText(backup.modified()), PAPER);
                    confirm.row(text(Message.RESTORE_SLOT), true, () -> fileJob(title, false, () -> {
                        var result = SaveArchive.restore(hdd, getCacheDir().toPath(), title.name(), backup);
                        return () -> update(Message.SAVE_IMPORTED, result.installed(), result.skipped());
                    }));
                    confirm.row(text(Message.CANCEL), false, () -> {});
                    confirm.show();
                });
                sheet.show();
            };
        });
    }

    private void previewArchive(Uri uri, GameTitle title) {
        fileJob(title, false, () -> {
            Path cache = getCacheDir().toPath();
            Path preview = Files.createTempDirectory(cache, "preview-");
            List<SaveArchive.Slot> slots;
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                if (input == null) throw new IOException("Missing input");
                SaveArchive.importSaves(input, cache, preview, null, title.name());
                slots = SaveArchive.slots(preview, title.name());
            } finally { SaveArchive.removeTree(preview); }
            return () -> {
                ChoiceSheet sheet = new ChoiceSheet(text(Message.SAVE_IMPORT) + " · " + title.name());
                sheet.note(text(Message.SAVE_BACKUP_HINT), PAPER);
                sheet.row(text(Message.ALL_SLOTS), true, () -> transferSaves(uri, title, true, null));
                for (var slot : slots) sheet.row(slot.name() + " · " + slot.id(), false,
                        () -> transferSaves(uri, title, true, slot.id()));
                sheet.show();
            };
        });
    }

    private void chooseLogDestination() {
        Intent picker = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/zip").putExtra(Intent.EXTRA_TITLE, "THXC-" + game.name() + "-logs.zip");
        try { startActivityForResult(picker, EXPORT_LOG + game.ordinal()); }
        catch (ActivityNotFoundException e) { update(Message.NO_FILE_MANAGER); }
    }

    private void exportLogs(Uri uri, GameTitle title) {
        fileJob(title, true, () -> {
            Path internal = getFilesDir().toPath();
            if (title != GameTitle.THUG2) internal = internal.resolve(title.name().toLowerCase(Locale.ROOT));
            Path logDir = saveHdd(title).resolveSibling("logs");
            String cpu = android.os.Build.VERSION.SDK_INT >= 31 ? android.os.Build.SOC_MODEL : android.os.Build.HARDWARE;
            String info = "THXC " + versionName() + " · " + title.name() + "\nAndroid " + android.os.Build.VERSION.RELEASE
                    + "\n" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                    + "\nCPU: " + cpu + " " + Arrays.toString(android.os.Build.SUPPORTED_ABIS) + "\n";
            int count;
            try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Missing output");
                count = GameLogs.write(output, logDir, internal.resolve("compile/compiler.log"), title.name(), info);
            }
            return () -> {
                ChoiceSheet sheet = new ChoiceSheet(text(count == 0 ? Message.NO_LOGS : Message.LOG_READY));
                sheet.note(text(Message.LOG_HINT), PAPER);
                sheet.row(text(Message.SHARE_LOG), true, () -> shareDocument(uri, "application/zip", Message.LOG_ERROR));
                sheet.show();
            };
        });
    }

    private void addSaveBackups(LinearLayout page) {
        LinearLayout row = card();
        row.addView(label(text(Message.SAVE_BACKUPS) + " · " + game.name(), 16, PAPER));
        addRow(row, label(text(Message.SAVE_BACKUP_HINT), 13, PAPER), dp(6));
        actionButton(row, Message.MANAGE, () -> manageSlots(game));
        actionButton(row, Message.SAVE_IMPORT, () -> chooseSaveArchive(true));
        actionButton(row, Message.SAVE_EXPORT, () -> chooseSaveArchive(false));
        addRow(page, row, dp(12));
        LinearLayout stats = card();
        stats.addView(label(game.title, 16, PAPER));
        playSummary = label("", 14, PAPER);
        refreshSummary();
        addRow(stats, playSummary, dp(8));
        actionButton(stats, Message.PLAY_ALL, this::showPlayTimes);
        actionButton(stats, Message.LOG_EXPORT, this::chooseLogDestination);
        addRow(page, stats, dp(12));
    }

    private void chooseSaveArchive(boolean read) { chooseSaveArchive(read, null); }

    private void chooseSaveArchive(boolean read, String slot) {
        pendingSlot = slot;
        if (compiling || importing || (game != GameTitle.THPS3 && !allowStorage())) return;
        if (gameProcessRunning(game)) {
            update(Message.AUTOSAVE_RUNNING);
            return;
        }
        Intent picker = new Intent(read ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType(read ? "*/*" : "application/zip");
        if (!read) picker.putExtra(Intent.EXTRA_TITLE, "THXC-" + game.name() + (slot == null ? "-saves.zip" : "-" + slot + ".zip"));
        try {
            startActivityForResult(picker, (read ? IMPORT_SAVE_BASE : slot == null ? EXPORT_SAVE_BASE : EXPORT_SLOT) + game.ordinal());
        } catch (ActivityNotFoundException e) {
            update(Message.NO_FILE_MANAGER);
        }
    }

    private Path saveHdd(GameTitle title) {
        return title == GameTitle.THPS3
                ? new File(new File(getFilesDir(), "thps3"), "hdd").toPath()
                : new File(title.folder(), "hdd").toPath();
    }

    private Path saveMarker(GameTitle title) throws IOException {
        File parent = title == GameTitle.THPS3 ? new File(getFilesDir(), "thps3") : getExternalFilesDir(null);
        if (parent == null) throw new IOException("Settings directory unavailable");
        String name = switch (title) {
            case THUG2 -> "autosave-slot";
            case THUG -> "thug-autosave-slot";
            case THPS3 -> "thps3-autosave-slot";
            case THPS4 -> "thps4-autosave-slot";
            case THAW -> "thaw-autosave-slot";
        };
        return new File(parent, name).toPath();
    }

    private void transferSaves(Uri uri, GameTitle title, boolean read, String slot) {
        if (importing || compiling) return;
        if (gameProcessRunning(title)) {
            update(Message.AUTOSAVE_RUNNING);
            return;
        }
        importing = true;
        update(Message.SAVE_BUSY);
        new Thread(() -> {
            Path temporary = null;
            try {
                Path hdd = saveHdd(title), marker = saveMarker(title);
                if (read) {
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Missing input");
                        SaveArchive.Result result = SaveArchive.importSaves(input, getCacheDir().toPath(),
                                hdd, marker, title.name(), slot);
                        update(Message.SAVE_IMPORTED, result.installed(), result.skipped());
                    }
                } else {
                    temporary = Files.createTempFile(getCacheDir().toPath(), "thxc-export-", ".zip");
                    try (var output = Files.newOutputStream(temporary)) {
                        SaveArchive.exportSaves(hdd, marker, title.name(), output, slot);
                    }
                    try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                        if (output == null) throw new IOException("Missing output");
                        Files.copy(temporary, output);
                    }
                    update(Message.SAVE_EXPORTED);
                }
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                android.util.Log.w("THXC", "Save archive transfer failed", e);
                update(Message.SAVE_ERROR);
            } finally {
                if (temporary != null) {
                    try { Files.deleteIfExists(temporary); } catch (IOException ignored) {}
                }
                runOnUiThread(() -> {
                    importing = false;
                    if (section == Section.QUICK && body != null) refreshCurrentPage();
                });
            }
        }, "thxc-save-transfer").start();
    }

    private boolean gameProcessRunning(GameTitle title) {
        String suffix = switch (title) {
            case THUG2 -> "thug2";
            case THUG -> "thug";
            case THPS3 -> "thps3";
            case THPS4 -> "thps4";
            case THAW -> "thaw";
        };
        var manager = getSystemService(android.app.ActivityManager.class);
        if (manager == null) return true;
        var running = manager.getRunningAppProcesses();
        if (running == null) return true;
        for (var entry : running) if ((getPackageName() + ":" + suffix).equals(entry.processName)) return true;
        return false;
    }

    private boolean autosaveSupported() {
        return game == GameTitle.THUG2 || game == GameTitle.THUG || game == GameTitle.THPS4
                || game == GameTitle.THPS3 || game == GameTitle.THAW;
    }

    private void addAutosaveSetting(LinearLayout page) {
        LinearLayout row = card();
        row.addView(label(text(Message.AUTOSAVE) + " · " + game.name(), 16, PAPER));
        autosaveButton = chip();
        refreshAutosaveButton();
        addRow(row, autosaveButton, dp(8));
        if (autosaveSupported()) {
            addRow(row, label(text(Message.AUTOSAVE_EXPERIMENTAL), 13, accent), dp(8));
            Message hint = switch (game) {
                case THAW -> Message.THAW_AUTOSAVE_HINT;
                case THPS3 -> Message.THPS3_AUTOSAVE_HINT;
                default -> Message.AUTOSAVE_HINT;
            };
            addRow(row, label(text(hint), 13, PAPER), dp(4));
        }
        addRow(page, row, dp(14));
    }

    private void saveAutosaveSetting(GameTitle title, boolean enabled) {
        if (compiling || title != game || !autosaveSupported()) return;
        // A running game still owns its TOML file and saves it when the panel closes.
        String process = getPackageName() + ":" + title.name().toLowerCase(Locale.ROOT);
        var running = getSystemService(android.app.ActivityManager.class).getRunningAppProcesses();
        if (running != null) for (var entry : running) {
            if (process.equals(entry.processName)) {
                Toast.makeText(this, text(Message.AUTOSAVE_RUNNING), Toast.LENGTH_LONG).show();
                return;
            }
        }
        try {
            GameAutosaveSettings.write(getExternalFilesDir(null), title.name(), enabled);
        } catch (IOException | SecurityException e) {
            android.util.Log.w("THXC", "Could not change autosave setting", e);
            update(Message.AUTOSAVE_SAVE_ERROR);
        }
        refreshAutosaveButton();
    }

    private void refreshAutosaveButton() {
        if (autosaveButton == null) return;
        if (!autosaveSupported()) {
            autosaveButton.setText(text(Message.AUTOSAVE_UNAVAILABLE));
            autosaveButton.setEnabled(false);
            return;
        }
        try {
            GameTitle title = game;
            boolean enabled = GameAutosaveSettings.read(getExternalFilesDir(null), title.name());
            autosaveButton.setText(text(enabled ? Message.AUTOSAVE_ON : Message.AUTOSAVE_OFF) + " ▾");
            autosaveButton.setOnClickListener(v -> choose(Message.AUTOSAVE, new Boolean[]{true, false},
                    enabled, value -> text(value ? Message.AUTOSAVE_ON : Message.AUTOSAVE_OFF),
                    value -> { if (value != enabled) saveAutosaveSetting(title, value); }));
            autosaveButton.setContentDescription(text(Message.AUTOSAVE) + ", "
                    + text(enabled ? Message.AUTOSAVE_ON : Message.AUTOSAVE_OFF));
            autosaveButton.setEnabled(!compiling);
        } catch (IOException | SecurityException e) {
            android.util.Log.w("THXC", "Could not read autosave setting", e);
            autosaveButton.setText(text(Message.AUTOSAVE_READ_ERROR));
            autosaveButton.setEnabled(false);
        }
    }

    private static final int EXPORT_LAYOUT = 340, IMPORT_LAYOUT = 350, EXPORT_SETTINGS = 360;

    private static final int IMPORT_SETTINGS = 380;

    private void previewSettings(Uri uri) {
        fileJob(game, Message.SETTINGS_INVALID, () -> {
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                SettingsImport archive = SettingsImport.read(this, input);
                return () -> chooseSettings(archive);
            }
        });
    }

    private void chooseSettings(SettingsImport archive) {
        ChoiceSheet sheet = new ChoiceSheet(text(Message.SETTINGS_IMPORT));
        sheet.note(text(Message.SETTINGS_SCOPE), PAPER);
        var selected = new java.util.LinkedHashSet<String>();
        var boxes = new ArrayList<android.widget.CheckBox>();
        for (int i = -1; i < GameTitle.values().length; i++) {
            GameTitle title = i < 0 ? null : GameTitle.values()[i];
            String key = title == null ? "launcher" : title.name();
            var box = new android.widget.CheckBox(this);
            box.setText(title == null ? text(Message.LAUNCHER_ONLY) : title.title);
            box.setTextColor(PAPER);
            box.setButtonTintList(ColorStateList.valueOf(accent));
            box.setMinHeight(dp(44));
            box.setChecked(true);
            selected.add(key);
            boxes.add(box);
            addRow(sheet.rows, box, dp(2));
        }
        Button toggle = chip();
        toggle.setText(text(Message.CLEAR_SELECTION));
        toggle.setOnClickListener(v -> {
            boolean check = selected.size() != boxes.size();
            for (var box : boxes) box.setChecked(check);
        });
        addRow(sheet.rows, toggle, dp(6));
        Button accept = sheet.row(text(Message.APPLY_SETTINGS), true, () -> {
            var scope = new java.util.LinkedHashSet<>(selected);
            settingsTransaction(() -> archive.apply(this, scope));
        });
        for (int i = 0; i < boxes.size(); i++) {
            String key = i == 0 ? "launcher" : GameTitle.values()[i-1].name();
            boxes.get(i).setOnCheckedChangeListener((view, checked) -> {
                if (checked) selected.add(key); else selected.remove(key);
                accept.setEnabled(!selected.isEmpty());
                accept.setAlpha(selected.isEmpty() ? .45f : 1f);
                toggle.setText(text(selected.size() == boxes.size() ? Message.CLEAR_SELECTION : Message.SELECT_ALL_SETTINGS));
            });
        }
        sheet.show();
    }

    private interface SettingsChange { void run() throws IOException; }

    private void settingsTransaction(SettingsChange change) {
        for (GameTitle choice : GameTitle.values()) {
            if (gameProcessRunning(choice)) { update(Message.AUTOSAVE_RUNNING); return; }
        }
        fileJob(game, Message.SETTINGS_ERROR, () -> {
            change.run();
            return () -> {
                language = Language.restore(launcherPreferences.getString(PREF_LANGUAGE, "en"));
                Toast.makeText(this, text(Message.SETTINGS_DONE), Toast.LENGTH_LONG).show();
                recreate();
            };
        });
    }

    private void addPreferencesCard(LinearLayout page) {
        LinearLayout row = card();
        row.addView(label(text(Message.SETTINGS_FILES), 16, PAPER));
        actionButton(row, Message.SETTINGS_EXPORT, () -> pickSettings(EXPORT_SETTINGS));
        actionButton(row, Message.SETTINGS_IMPORT, () -> pickSettings(IMPORT_SETTINGS));
        if (SettingsImport.hasBackup(this)) actionButton(row, Message.SETTINGS_UNDO, () -> {
            ChoiceSheet confirm = new ChoiceSheet(text(Message.SETTINGS_UNDO));
            confirm.note(text(Message.SETTINGS_BACK), PAPER);
            confirm.row(text(Message.SETTINGS_UNDO), true, () -> settingsTransaction(() -> SettingsImport.restore(this)));
            confirm.show();
        });
        actionButton(row, Message.GAME_RESET, () -> {
            GameTitle title = game;
            ChoiceSheet confirm = new ChoiceSheet(text(Message.GAME_RESET) + " · " + title.name());
            confirm.note(text(Message.RESET_NOTE), PAPER);
            confirm.row(text(Message.GAME_RESET), false, () -> settingsJob(title, () -> {
                SettingsFiles.reset(this, title.name());
                return () -> update(Message.RESET_OK, title.name());
            }));
            confirm.show();
        });
        addRow(page, row, dp(12));
    }

    private void showPlayTimes() {
        ChoiceSheet sheet = new ChoiceSheet(text(Message.PLAY_ALL));
        long total = 0;
        for (GameTitle choice : GameTitle.values()) {
            long time = PlayTime.read(this, choice.name()).total();
            total += time;
            sheet.note(choice.title + "\n" + durationText(time), PAPER);
        }
        sheet.note(text(Message.PLAY_ALL) + " · " + durationText(total), accent);
        sheet.show();
    }

    private void pickSettings(int request) {
        if (importing || compiling) return;
        boolean read = request == IMPORT_LAYOUT || request == IMPORT_SETTINGS;
        Intent picker = new Intent(read ? Intent.ACTION_OPEN_DOCUMENT : Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType(read ? "*/*" : request == EXPORT_SETTINGS ? "application/zip" : "application/octet-stream");
        if (!read) picker.putExtra(Intent.EXTRA_TITLE, request == EXPORT_SETTINGS ? "THXC-settings.zip"
                : "THXC-" + game.name() + "-controls.thxc");
        try { startActivityForResult(picker, request + game.ordinal()); }
        catch (ActivityNotFoundException e) { update(Message.NO_FILE_MANAGER); }
    }

    private void settingsJob(GameTitle title, FileJob job) {
        if (gameProcessRunning(title)) { update(Message.AUTOSAVE_RUNNING); return; }
        fileJob(title, Message.SETTINGS_ERROR, job);
    }

    private void settingsResult(int operation, GameTitle title, Uri uri) {
        if (operation == IMPORT_SETTINGS) { previewSettings(uri); return; }
        if (operation == EXPORT_SETTINGS) {
            for (GameTitle choice : GameTitle.values()) {
                if (gameProcessRunning(choice)) { update(Message.AUTOSAVE_RUNNING); return; }
            }
        }
        settingsJob(title, () -> {
            if (operation == IMPORT_LAYOUT) {
                try (InputStream input = getContentResolver().openInputStream(uri)) {
                    if (input == null) throw new IOException("Missing layout");
                    var profile = LayoutFile.read(input);
                    return () -> confirmLayout(title, profile);
                }
            }
            boolean all = operation == EXPORT_SETTINGS;
            try (var output = getContentResolver().openOutputStream(uri, "wt")) {
                if (output == null) throw new IOException("Missing destination");
                if (all) SettingsFiles.export(this, output,
                        Arrays.stream(GameTitle.values()).map(GameTitle::name).toArray(String[]::new));
                else output.write(LayoutFile.encode(title.name(), ControlTransfers.source(this, title.name())));
            }
            return () -> {
                ChoiceSheet saved = new ChoiceSheet(text(all ? Message.LOG_READY : Message.LAYOUT_SAVED));
                if (all) saved.note(text(Message.CONFIG_WARNING), PAPER);
                saved.row(text(Message.SHARE_LOG), true, () -> shareDocument(uri,
                        all ? "application/zip" : "application/octet-stream", Message.SETTINGS_ERROR));
                saved.show();
            };
        });
    }

    private void shareDocument(Uri uri, String type, Message error) {
        Intent send = new Intent(Intent.ACTION_SEND).setType(type)
                .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        send.setClipData(android.content.ClipData.newRawUri("THXC", uri));
        try { startActivity(Intent.createChooser(send, text(Message.SHARE_LOG))); }
        catch (ActivityNotFoundException | SecurityException e) { update(error); }
    }

    private void confirmLayout(GameTitle title, LayoutFile.Profile profile) {
        ChoiceSheet confirm = new ChoiceSheet(text(Message.LAYOUT_IMPORT));
        confirm.note(profile.game() + " → " + title.name() + "\n" + text(Message.LAYOUT_NOTE), PAPER);
        confirm.row(text(Message.LAYOUT_IMPORT), true, () -> settingsJob(title, () -> {
            SettingsFiles.apply(this, title.name(), profile.payload());
            return () -> update(Message.LAYOUT_NOTE);
        }));
        confirm.show();
    }

    private void addControlTransfers(LinearLayout page) {
        LinearLayout row = card();
        row.addView(label(text(Message.TRANSFER), 16, PAPER));
        Button load = chip();
        load.setText(text(Message.LOAD_FROM));
        load.setOnClickListener(v -> chooseControlTransfer(true));
        addRow(row, load, dp(8));
        Button copy = chip();
        copy.setText(text(Message.COPY_TO));
        copy.setOnClickListener(v -> chooseControlTransfer(false));
        addRow(row, copy, dp(8));
        actionButton(row, Message.LAYOUT_EXPORT, () -> pickSettings(EXPORT_LAYOUT));
        actionButton(row, Message.LAYOUT_IMPORT, () -> pickSettings(IMPORT_LAYOUT));
        if (SettingsFiles.hasUndo(this, game.name())) actionButton(row, Message.LAYOUT_UNDO, () -> {
            GameTitle title = game;
            settingsJob(title, () -> {
                var old = SettingsFiles.previous(this, title.name());
                return () -> confirmLayout(title, old);
            });
        });
        addRow(page, row, dp(14));
    }

    private void chooseControlTransfer(boolean load) {
        GameTitle current = game;
        List<GameTitle> others = new ArrayList<>();
        for (GameTitle choice : GameTitle.values()) if (choice != current) others.add(choice);
        ChoiceSheet sheet = new ChoiceSheet(text(load ? Message.LOAD_FROM : Message.COPY_TO));
        for (GameTitle other : others) {
            sheet.row(other.title, false, () -> confirmTransfer(load ? other : current,
                    java.util.Collections.singletonList(load ? current : other)));
        }
        if (!load) sheet.row(text(Message.COPY_ALL), true, () -> confirmTransfer(current, others));
        sheet.show();
    }

    private void confirmTransfer(GameTitle source, List<GameTitle> targets) {
        List<String> names = new ArrayList<>();
        for (GameTitle target : targets) names.add(target.name());
        ChoiceSheet sheet = new ChoiceSheet(text(Message.TRANSFER));
        sheet.note(source.name() + "  →  " + String.join(", ", names), accent);
        sheet.note(targets.size() == 1 ? text(Message.REPLACE_LAYOUT, names.get(0))
                : text(Message.REPLACE_ALL), PAPER);
        sheet.row(text(Message.COPY), true, () -> {
            // Read once so every destination receives the same profile.
            String payload = ControlTransfers.copySource(this, source.name());
            if (payload.isEmpty()) {
                Toast.makeText(this, text(Message.NEED_LAYOUT, source.name()), Toast.LENGTH_LONG).show();
                return;
            }
            List<String> failed = new ArrayList<>();
            for (String name : names) {
                if (!ControlTransfers.queue(this, name, payload)) failed.add(name);
            }
            String result = failed.isEmpty() ? text(Message.COPIED) + " · " + names.size()
                    : text(Message.COPY_ERROR) + " · " + String.join(", ", failed);
            Toast.makeText(this, result, Toast.LENGTH_LONG).show();
        });
        sheet.show();
    }

    private void addControlPresets(LinearLayout page) {
        LinearLayout row = card();
        row.addView(label(text(Message.CONTROLS), 16, PAPER));
        Button button = chip();
        button.setText(text(preset.label) + " ▾");
        button.setOnClickListener(v -> choose(Message.CONTROLS, Preset.values(), preset,
                value -> text(value.label), choice -> {
            preset = choice;
            launcherPreferences.edit().putInt("inputMode", preset.id).apply();
            button.setText(text(preset.label) + " ▾");
        }));
        addRow(row, button, dp(8));
        addRow(row, label(text(Message.PAD_HINT), 13, PAPER), dp(8));
        addRow(page, row, dp(14));
    }

    private void addMotionSetting(LinearLayout page) {
        LinearLayout setting = card();
        TextView speedLabel = label("", 16, PAPER);
        speedLabel.setTypeface(Typeface.DEFAULT_BOLD);
        setting.addView(speedLabel);

        SeekBar speed = new SeekBar(this);
        speed.setMax(MOTION_SPEEDS.length - 1);
        for (int i = 0; i < MOTION_SPEEDS.length; ++i) {
            if (motionSpeed == MOTION_SPEEDS[i]) speed.setProgress(i);
        }
        speed.setContentDescription(text(Message.MOTION_SPEED));
        ColorStateList tint = ColorStateList.valueOf(accent);
        speed.setProgressTintList(tint);
        speed.setThumbTintList(tint);
        speed.setMinimumHeight(dp(48));
        showMotionSpeed(speed, speedLabel);
        speed.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int position, boolean fromUser) {
                if (!fromUser) return;
                motionSpeed = MOTION_SPEEDS[position];
                launcherPreferences.edit().putInt(PREF_MOTION_SPEED, motionSpeed).apply();
                showMotionSpeed(bar, speedLabel);
            }

            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        addRow(setting, speed, dp(4));
        addRow(page, setting, dp(14));
    }

    private void showMotionSpeed(SeekBar bar, TextView label) {
        String value = motionSpeed == 0 ? text(Message.MOTION_OFF) : motionSpeed + "%";
        label.setText(text(Message.MOTION_SPEED) + " · " + value);
        if (Build.VERSION.SDK_INT >= 30) bar.setStateDescription(value);
    }

    private void addResolution(LinearLayout page) {
        LinearLayout graphics = card();
        graphics.addView(label(text(Message.GRAPHICS), 16, PAPER));
        Button res = chip();
        res.setText(renderLabel(renderScale) + " ▾");
        res.setOnClickListener(v -> choose(Message.GRAPHICS,
                Arrays.stream(RENDER_SCALES).boxed().toArray(Integer[]::new), renderScale,
                this::renderLabel, scale -> {
            renderScale = scale;
            launcherPreferences.edit().putInt("renderScale", renderScale).apply();
            res.setText(renderLabel(renderScale) + " ▾");
        }));
        addRow(graphics, res, dp(8));
        addRow(graphics, label(text(Message.RENDER_HINT), 13, PAPER), dp(8));
        addRow(page, graphics, dp(14));
    }

    private void showMods(LinearLayout page) {
        heading(page, Message.MODS);
        LinearLayout[] cols = lanes(page, columns(248, 2));
        LinearLayout mods = card();
        mods.addView(label(text(Message.MOD_MODE), 16, PAPER));
        Button mode = chip();
        mode.setText(modsModeLabel(modsMode(game)) + " ▾");
        mode.setOnClickListener(v -> choose(Message.MOD_MODE, new Integer[]{-1, 1, 0},
                modsMode(game), this::modsModeLabel, value -> {
            launcherPreferences.edit().putInt("modsMode." + game.name(), value).apply();
            mode.setText(modsModeLabel(value) + " ▾");
        }));
        addRow(mods, mode, dp(8));
        if (!wide()) addModHelp(mods);
        importButton = chip();
        importButton.setText(text(Message.MOD_IMPORT));
        importButton.setOnClickListener(v -> chooseModZip());
        if (!wide()) addRow(mods, importButton, dp(10));

        Button folder = chip();
        folder.setText(text(Message.MOD_FOLDER));
        folder.setOnClickListener(v -> {
            if (!allowStorage()) return;
            File target = GameStorage.modsFolder(SHARED_STORAGE, game.name());
            if (target.isDirectory() || target.mkdirs()) openFolder(target);
            else update(Message.MOD_FOLDER_ERROR);
        });
        if (wide()) {
            LinearLayout actions = strip(mods, 6);
            cell(actions, importButton, 1);
            cell(actions, folder, 1);
        } else addRow(mods, folder, dp(8));
        addRow(mods, label(text(Message.MOD_RESTART), 13, PAPER), dp(8));
        addRow(cols[0], mods, dp(12));

        LinearLayout packs = card();
        packs.addView(label(text(Message.MOD_PACKS), 16, PAPER));
        modList = label("", 14, PAPER);
        addRow(packs, modList, dp(6));
        addRow(cols[cols.length-1], packs, dp(12));
        if (wide()) {
            LinearLayout help = card();
            addModHelp(help);
            addRow(cols[1], help, dp(6));
        }
        refreshMods();

    }

    private void addModHelp(LinearLayout view) {
        addRow(view, label(text(Message.MOD_HINT, game.name()), 13, PAPER), dp(wide() ? 0 : 8));
        addRow(view, label(text(Message.MOD_PNG_HINT), 13, PAPER), dp(6));
    }

    private int modsMode(GameTitle title) {
        // Only previously exposed games inherit the old shared setting.
        int legacy = title == GameTitle.THUG ? -1 : launcherPreferences.getInt("modsMode", -1);
        return Math.max(-1, Math.min(1, launcherPreferences.getInt("modsMode." + title.name(), legacy)));
    }

    private static boolean hasModFolders(File root) {
        File[] dirs = root.listFiles(file -> file.isDirectory() &&
                (file.getName().equalsIgnoreCase("data") || file.getName().equalsIgnoreCase("Textures")));
        return dirs != null && dirs.length > 0;
    }

    private void refreshMods() {
        importButton.setEnabled(!importing && !compiling);
        if (!hasStorage()) {
            modList.setText(text(Message.STORAGE));
            return;
        }
        File root = GameStorage.modsFolder(SHARED_STORAGE, game.name());
        List<String> names = new ArrayList<>();
        if (hasModFolders(root)) names.add(text(Message.MOD_LOOSE));
        File[] packs = root.listFiles(file -> file.isDirectory() && hasModFolders(file));
        if (packs != null) {
            Arrays.sort(packs, (left, right) -> left.getName().compareToIgnoreCase(right.getName()));
            for (File pack : packs) names.add(pack.getName());
        }
        modList.setText(names.isEmpty() ? text(Message.MOD_EMPTY) : String.join("\n", names));
    }

    private String renderLabel(int value) {
        return value == 0 ? text(Message.FOLLOW_GAME) : value + "%";
    }

    private String modsModeLabel(int value) {
        if (value == 1) return text(Message.MOD_ON);
        if (value == 0) return text(Message.MOD_OFF);
        return text(Message.FOLLOW_GAME);
    }

    private void chooseModZip() {
        if (importing || compiling || !allowStorage()) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        picker.setType("application/zip");
        picker.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                "application/zip", "application/x-zip-compressed", "application/octet-stream"});
        try {
            startActivityForResult(picker, IMPORT_MOD_BASE + game.ordinal());
        } catch (ActivityNotFoundException e) {
            update(Message.NO_FILE_MANAGER);
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == ADD_IMAGES) { scanImages(data); return; }
        if (data.getData() == null) return;
        for (int base : new int[]{EXPORT_LAYOUT, IMPORT_LAYOUT, EXPORT_SETTINGS, IMPORT_SETTINGS}) {
            int index = requestCode - base;
            if (index >= 0 && index < GameTitle.values().length) {
                settingsResult(base, GameTitle.values()[index], data.getData());
                return;
            }
        }
        if (requestCode == IMPORT_WALLPAPER) {
            importWallpaper(data.getData());
            return;
        }
        if (importing || compiling) return;
        int saveIndex = requestCode - IMPORT_SAVE_BASE;
        if (saveIndex >= 0 && saveIndex < GameTitle.values().length) {
            previewArchive(data.getData(), GameTitle.values()[saveIndex]);
            return;
        }
        saveIndex = requestCode - EXPORT_SAVE_BASE;
        if (saveIndex >= 0 && saveIndex < GameTitle.values().length) {
            transferSaves(data.getData(), GameTitle.values()[saveIndex], false, null);
            return;
        }
        saveIndex = requestCode - EXPORT_SLOT;
        if (saveIndex >= 0 && saveIndex < GameTitle.values().length) {
            if (pendingSlot != null) transferSaves(data.getData(), GameTitle.values()[saveIndex], false, pendingSlot);
            else update(Message.SAVE_ERROR);
            pendingSlot = null;
            return;
        }
        saveIndex = requestCode - EXPORT_LOG;
        if (saveIndex >= 0 && saveIndex < GameTitle.values().length) {
            exportLogs(data.getData(), GameTitle.values()[saveIndex]);
            return;
        }
        for (GameTitle choice : GameTitle.values()) {
            if (requestCode == choice.imageRequest) {
                ChoiceSheet confirm = new ChoiceSheet(text(Message.CHOOSE_IMAGE) + " · " + choice.name());
                confirm.note(text(Message.MOVE_WARNING), PAPER);
                confirm.row(text(Message.MOVE_ACCEPT), true, () -> importGameImage(data.getData(), choice));
                confirm.show();
                return;
            }
        }
        // Preserve the destination across picker activity recreation.
        int index = requestCode - IMPORT_MOD_BASE;
        if (index < 0 || index >= GameTitle.values().length) return;
        GameTitle destination = GameTitle.values()[index];
        Uri source = data.getData();
        File root = GameStorage.modsFolder(SHARED_STORAGE, destination.name());
        importing = true;
        if (importButton != null) importButton.setEnabled(false);
        if (start != null) start.setEnabled(false);
        update(Message.MOD_IMPORTING);
        new Thread(() -> {
            try {
                String name = "Mod";
                try (var cursor = getContentResolver().query(source,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null)
                        name = cursor.getString(0);
                }
                try (InputStream input = getContentResolver().openInputStream(source)) {
                    if (input == null) throw new IOException("Missing ZIP stream");
                    update(Message.MOD_IMPORTED, ModArchive.install(input, root.toPath(), name));
                }
            } catch (ModArchive.BadLayout e) {
                update(Message.MOD_BAD_ZIP);
            } catch (ModArchive.TooLarge e) {
                update(Message.MOD_TOO_BIG);
            } catch (IOException | SecurityException | IllegalArgumentException e) {
                android.util.Log.w("THUG2", "Mod import failed", e);
                update(Message.MOD_IMPORT_ERROR);
            } finally {
                runOnUiThread(() -> {
                    importing = false;
                    if (start != null) start.setEnabled(!compiling);
                    if (modList != null) refreshMods();
                });
            }
        }, "thug2-mod-import").start();
    }

    private void addCredits(LinearLayout page) {
        LinearLayout info = card();
        TextView name = label(text(Message.ABOUT), 17, PAPER);
        name.setTypeface(Typeface.DEFAULT_BOLD);
        info.addView(name);
        addRow(info, label("Android · " + versionName(), 13, accent), dp(4));
        addRow(info, label(text(Message.CREDIT_FORK), 14, PAPER), dp(13));
        addRow(info, label(text(Message.CREDIT_ORIGINAL), 14, PAPER), dp(8));
        Button github = chip();
        github.setText("GitHub · konfi1337 ↗");
        github.setOnClickListener(v -> openLink(GITHUB));
        addRow(info, github, dp(13));
        Button upstream = chip();
        upstream.setText(text(Message.UPSTREAM));
        upstream.setOnClickListener(v -> openLink(UPSTREAM));
        addRow(info, upstream, dp(8));
        addRow(page, info, dp(14));
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (android.content.pm.PackageManager.NameNotFoundException unexpected) {
            return "";
        }
    }

    private View shade;

    private void addBackdrop(FrameLayout surface) {
        artwork = backdropLayer(surface);
        departingArtwork = backdropLayer(surface);
        shade = new View(this);
        shade.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        shade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x64000000, 0x40000000, 0x78000000}));
        surface.addView(shade, new FrameLayout.LayoutParams(-1, -1));
        applySelectedTheme(false);
    }

    private ImageView backdropLayer(FrameLayout surface) {
        ImageView layer = new ImageView(this);
        layer.setScaleType(ImageView.ScaleType.CENTER_CROP);
        layer.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        surface.addView(layer, new FrameLayout.LayoutParams(-1, -1));
        return layer;
    }

    private void applySelectedTheme(boolean animate) {
        Bitmap background = loadTheme(theme, 1);
        if (background == null) {
            theme = Theme.defaultFor(game);
            background = loadTheme(theme, 1);
        }
        applyTheme(background, animate);
    }

    private void applyTheme(Bitmap next, boolean animate) {
        accent = theme == Theme.CUSTOM && next != null ? LauncherWallpaper.accent(next, theme.accent) : theme.accent;
        if (next == null) return;
        shade.setVisibility(theme == Theme.DARK ? View.GONE : View.VISIBLE);
        departingArtwork.animate().cancel();
        int duration = animate ? motionDuration(330) : 0;
        Drawable previous = artwork.getDrawable();
        Drawable.ConstantState previousState = previous == null ? null : previous.getConstantState();
        if (duration > 0 && previousState != null) {
            departingArtwork.setImageDrawable(previousState.newDrawable(getResources()));
            departingArtwork.setAlpha(1);
            departingArtwork.animate().alpha(0).setDuration(duration).setInterpolator(MOTION_EASE)
                    .withEndAction(() -> departingArtwork.setImageDrawable(null)).start();
        } else {
            departingArtwork.setImageDrawable(null);
        }
        artwork.setImageBitmap(next);
    }

    private Bitmap loadTheme(Theme choice, int sampleSize) {
        if (choice == Theme.DARK) {
            Bitmap solid = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            solid.eraseColor(0xFF202124);
            return solid;
        }
        return choice == Theme.CUSTOM ? LauncherWallpaper.load(getFilesDir(), sampleSize)
                : loadArtwork(choice.asset, sampleSize);
    }

    private Bitmap loadArtwork(String asset, int sampleSize) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        try (InputStream input = getAssets().open("launcher/" + asset)) {
            return BitmapFactory.decodeStream(input, null, options);
        } catch (IOException e) {
            android.util.Log.w("THUG2", "Launcher artwork unavailable: " + asset, e);
            return null;
        }
    }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout card() {
        LinearLayout layout = column();
        layout.setBackground(glass());
        if (landscape) layout.setPadding(dp(10), dp(7), dp(10), dp(7));
        else layout.setPadding(dp(13), dp(10), dp(13), dp(10));
        return layout;
    }

    private TextView label(String message, int size, int color) {
        TextView text = new TextView(this);
        text.setText(message);
        text.setTextSize(landscape && size >= 14 && size <= 17 ? size - 1 : size);
        if (landscape) text.setIncludeFontPadding(false);
        text.setTextColor(color);
        return text;
    }

    private void heading(LinearLayout page, Message message) {
        TextView heading = label(text(message), landscape ? 21 : 27, PAPER);
        heading.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        heading.setShadowLayer(dp(4), 0, dp(1), Color.BLACK);
        page.addView(heading);
    }

    private GradientDrawable surface(int fill, int radius, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(fill);
        background.setCornerRadius(dp(radius));
        if (stroke != Color.TRANSPARENT) background.setStroke(dp(1), stroke);
        return background;
    }

    private ColorStateList ripple() {
        return ColorStateList.valueOf((accent & 0xFFFFFF) | 0x40000000);
    }

    private GradientDrawable glass() {
        return surface(0xED1B1918, 10, theme == Theme.CUSTOM ? (accent & 0xFFFFFF) | 0x66000000 : 0x80666051);
    }

    private RippleDrawable selectableCard(boolean selected) {
        int stroke = (accent & 0xFFFFFF) | (selected ? 0xFF000000 : 0x55000000);
        int fill = theme == Theme.CUSTOM ? LauncherWallpaper.mix(INK, accent, selected ? .25f : .16f) : 0xE81B1918;
        return new RippleDrawable(ripple(), surface(fill, 11, stroke), null);
    }

    private Button chip() {
        Button chip = new Button(this);
        chip.setAllCaps(false);
        chip.setTextColor(PAPER);
        chip.setTextSize(landscape ? 13 : 14);
        chip.setMinHeight(dp(48));
        chip.setMinimumHeight(dp(48));
        if (landscape) chip.setPadding(dp(6), dp(4), dp(6), dp(4));
        else chip.setPadding(dp(10), dp(8), dp(10), dp(8));
        chip.setBackgroundTintList(null);
        chip.setBackground(selectableCard(false));
        return chip;
    }

    private Dialog activeSheet;

    private final class ChoiceSheet {
        private final Dialog dialog = new Dialog(LauncherActivity.this);
        private final LinearLayout rows = column();
        private final Button cancel = chip();

        ChoiceSheet(String title) {
            dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
            dialog.setCanceledOnTouchOutside(true);
            dialog.setOnDismissListener(d -> {
                if (activeSheet == dialog) activeSheet = null;
            });
            LinearLayout panel = column();
            panel.setBackground(surface(LauncherWallpaper.mix(INK, accent, .055f), 26, Color.TRANSPARENT));
            panel.setPadding(dp(16), dp(18), dp(16), dp(12));
            TextView heading = label(title, 21, PAPER);
            heading.setTypeface(Typeface.DEFAULT_BOLD);
            heading.setAccessibilityHeading(true);
            heading.setPadding(dp(8), 0, dp(8), dp(10));
            panel.addView(heading);
            ScrollView scroll = new ScrollView(LauncherActivity.this);
            scroll.addView(rows);
            panel.addView(scroll, new LinearLayout.LayoutParams(-1, -2, 1f));
            cancel.setText(text(Message.CANCEL));
            cancel.setTextColor(accent);
            cancel.setBackground(new RippleDrawable(ripple(), null, surface(PAPER, 24, 0)));
            cancel.setOnClickListener(v -> dialog.dismiss());
            addRow(panel, cancel, dp(8));
            dialog.setContentView(panel);
        }

        void note(String message, int color) {
            TextView detail = label(message, 15, color);
            detail.setPadding(dp(8), 0, dp(8), dp(8));
            addRow(rows, detail, dp(6));
        }

        Button row(String title, boolean highlight, Runnable action) {
            Button item = chip();
            item.setText(title);
            item.setTextSize(16);
            item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            item.setPadding(dp(18), dp(12), dp(18), dp(12));
            item.setTextColor(highlight ? INK : PAPER);
            if (highlight) item.setTypeface(Typeface.DEFAULT_BOLD);
            int fill = highlight ? accent : LauncherWallpaper.mix(INK, accent, .13f);
            item.setBackground(new RippleDrawable(highlight ? ColorStateList.valueOf(0x28000000) : ripple(),
                    surface(fill, 16, Color.TRANSPARENT), null));
            item.setOnClickListener(v -> {
                dialog.dismiss();
                action.run();
            });
            addRow(rows, item, dp(5));
            return item;
        }

        void show() {
            if (activeSheet != null) activeSheet.dismiss();
            activeSheet = dialog;
            android.view.Window window = dialog.getWindow();
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setDimAmount(.55f);
            window.setGravity(landscape ? Gravity.CENTER : Gravity.BOTTOM);
            int width = Math.min(dp(448), getResources().getDisplayMetrics().widthPixels - dp(28));
            WindowManager.LayoutParams params = window.getAttributes();
            params.y = landscape ? 0 : dp(16);
            window.setAttributes(params);
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT);
            dialog.show();
        }
    }

    private <T> void choose(Message title, T[] values, T current, Function<T, String> name, Consumer<T> apply) {
        ChoiceSheet sheet = new ChoiceSheet(text(title));
        for (T value : values) {
            boolean selected = value.equals(current);
            sheet.row(name.apply(value), selected, () -> apply.accept(value)).setSelected(selected);
        }
        sheet.show();
    }

    private void showLanguages() {
        choose(Message.LANGUAGE, Language.values(), language, value -> value.title, choice -> {
            language = choice;
            launcherPreferences.edit().putString(PREF_LANGUAGE, language.tag).apply();
            refreshCurrentPage();
            renderStatus();
        });
    }

    private String text(Message message, Object... args) {
        String format = message.translations[language.ordinal()];
        return args.length == 0 ? format : String.format(Locale.forLanguageTag(language.tag), format, args);
    }

    private void renderStatus() {
        status.setVisibility(currentStatus == null ? View.GONE : View.VISIBLE);
        if (currentStatus != null) status.setText(text(currentStatus, statusArgs));
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            update(Message.NO_BROWSER);
        }
    }

    private void openGameFolder() {
        File directory = game.folder();
        if (hasStorage()) directory.mkdirs();
        openFolder(directory);
    }

    private void openFolder(File target) {
        String relative = Environment.getExternalStorageDirectory().toPath().relativize(target.toPath()).toString();
        Uri folder = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + relative);
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(folder, DocumentsContract.Document.MIME_TYPE_DIR));
        } catch (ActivityNotFoundException | SecurityException unavailable) {
            Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI, target.isDirectory() ? folder
                    : DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:"));
            try {
                startActivity(picker);
            } catch (ActivityNotFoundException e) {
                update(Message.NO_FILE_MANAGER);
            }
        }
    }

    private static File[] gameImages(GameTitle title) {
        File[] images = title.folder().listFiles(file -> {
            return file.isFile() && ImageTransfer.hasImageExtension(file.getName());
        });
        if (images == null) return new File[0];
        Arrays.sort(images, (a, b) -> a.getName().compareToIgnoreCase(b.getName()));
        return images;
    }

    private File selectedImage(GameTitle title) {
        File[] images = gameImages(title);
        String imageName = launcherPreferences.getString(title.imageKey, "");
        if (imageName.isEmpty() && images.length == 1) return images[0];
        for (File file : images)
            if (file.getName().equals(imageName)) return file;
        return null;
    }

    private static final int ADD_IMAGES = 370;
    private boolean waitingForAccess;

    private void welcome() {
        if (launcherPreferences.getBoolean("welcomeSeen", false)) return;
        boolean returning = !launcherPreferences.getAll().isEmpty();
        try {
            var app = getPackageManager().getPackageInfo(getPackageName(), 0);
            returning |= app.firstInstallTime < app.lastUpdateTime;
        } catch (android.content.pm.PackageManager.NameNotFoundException ignored) {}
        launcherPreferences.edit().putBoolean("welcomeSeen", true).apply();
        if (returning || (hasStorage() && (!thps4Sources().isEmpty()
                || Arrays.stream(GameTitle.values()).anyMatch(t -> gameImages(t).length != 0)))) return;
        ChoiceSheet sheet = new ChoiceSheet(text(Message.WELCOME_TITLE));
        sheet.note(text(Message.WELCOME_NOTE), PAPER);
        sheet.row(text(Message.ADD_GAMES), true, this::chooseImages);
        sheet.cancel.setText(text(Message.SKIP_WELCOME));
        sheet.show();
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == 1 && waitingForAccess) {
            waitingForAccess = false;
            if (hasStorage()) shell.post(this::chooseImages);
        }
    }

    private void chooseImages() {
        if (importing || compiling) return;
        waitingForAccess = !hasStorage();
        if (!allowStorage()) return;
        waitingForAccess = false;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try { startActivityForResult(picker, ADD_IMAGES); }
        catch (ActivityNotFoundException e) { update(Message.NO_FILE_MANAGER); }
    }

    private static final class Candidate {
        final Uri uri;
        String name = "?";
        GameTitle title;
        Message status = Message.BAD_IMAGE;
        Path local;
        long size;
        boolean selected, sameFolder;
        Candidate(Uri uri) { this.uri = uri; }
    }

    private void inspect(Candidate item) throws Exception {
        try (var row = getContentResolver().query(item.uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row == null || !row.moveToFirst() || row.isNull(0)) return;
            item.name = row.getString(0);
        }
        if (!ImageTransfer.hasImageExtension(item.name) || !new File(item.name).getName().equals(item.name)) {
            item.status = Message.IMAGE_EXTENSION;
            return;
        }
        item.local = localGameImage(item.uri);
        byte[] executable;
        if (item.local != null) {
            item.size = Files.size(item.local);
            executable = XboxImage.readExecutable(item.local);
        } else {
            // Android's document provider can expose a seekable descriptor without a filesystem path.
            try (var descriptor = getContentResolver().openFileDescriptor(item.uri, "r")) {
                if (descriptor == null || descriptor.getStatSize() <= 0) {
                    item.status = Message.LOCAL_ONLY;
                    return;
                }
                item.size = descriptor.getStatSize();
                executable = XboxImage.readExecutable(new File("/proc/self/fd/" + descriptor.getFd()).toPath());
            }
        }
        if (executable == null) return;
        String id = ThugXboxRevision.titleId(executable);
        for (GameTitle choice : GameTitle.values()) {
            if (SaveArchive.titleId(choice.name()).equals(id)) item.title = choice;
            if (acceptedImageStatus(imageStatus(executable, choice))) {
                item.title = choice;
                boolean installed = gameImages(choice).length > 0 || (choice == GameTitle.THPS4 && !thps4Sources().isEmpty());
                item.sameFolder = item.local != null && item.local.getParent().equals(choice.folder().toPath().toRealPath());
                item.status = installed ? Message.DUPLICATE_IMAGE : Message.IMAGE_READY;
                return;
            }
        }
        item.status = Message.BAD_REVISION;
    }

    private void scanImages(Intent data) {
        var sources = new java.util.LinkedHashSet<Uri>();
        if (data.getData() != null) sources.add(data.getData());
        var clip = data.getClipData();
        if (clip != null) for (int i = 0; i < clip.getItemCount(); i++) sources.add(clip.getItemAt(i).getUri());
        sources.remove(null);
        if (sources.isEmpty() || importing || compiling) return;
        runBatch(() -> {
            List<Candidate> items = new ArrayList<>();
            var seen = java.util.EnumSet.noneOf(GameTitle.class);
            for (Uri uri : sources) {
                Candidate item = new Candidate(uri);
                update(Message.SCAN_IMAGES, items.size() + 1, sources.size());
                try { inspect(item); }
                catch (Exception | LinkageError error) { item.status = Message.IMAGE_IMPORT_ERROR; }
                if (item.status == Message.IMAGE_READY && !seen.add(item.title)) item.status = Message.DUPLICATE_IMAGE;
                item.selected = item.status == Message.IMAGE_READY;
                items.add(item);
            }
            return () -> previewImages(items);
        });
    }

    private void runBatch(java.util.function.Supplier<Runnable> job) {
        importing = true;
        if (start != null) start.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        new Thread(() -> {
            Runnable finish;
            try { finish = job.get(); }
            catch (RuntimeException | LinkageError ex) { finish = () -> update(Message.IMAGE_IMPORT_ERROR); }
            Runnable done = finish;
            runOnUiThread(() -> {
                importing = false;
                if (isDestroyed() || isFinishing()) return;
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                update(null);
                refreshCurrentPage();
                done.run();
            });
        }, "thxc-collection").start();
    }

    private void previewImages(List<Candidate> items) {
        ChoiceSheet sheet = new ChoiceSheet(text(Message.ADD_GAMES));
        List<android.widget.CheckBox> choices = new ArrayList<>();
        for (Candidate item : items) {
            var box = new android.widget.CheckBox(this);
            box.setTextColor(PAPER);
            box.setButtonTintList(ColorStateList.valueOf(accent));
            box.setChecked(item.selected);
            box.setEnabled(item.status == Message.IMAGE_READY || item.status == Message.DUPLICATE_IMAGE);
            box.setText(item.name + "\n" + (item.title == null ? "" : item.title.title + "\n")
                    + text(item.status) + (item.size > 0 ? " · " + sizeText(item.size) : ""));
            choices.add(box);
            addRow(sheet.rows, box, dp(8));
        }
        var move = new android.widget.CheckBox(this);
        move.setTextColor(PAPER);
        move.setButtonTintList(ColorStateList.valueOf(accent));
        move.setText(text(Message.MOVE_LOCAL));
        addRow(sheet.rows, move, dp(12));
        TextView space = label("", 14, PAPER);
        addRow(sheet.rows, space, dp(8));
        Button accept = sheet.row(text(Message.IMPORT_SELECTED), true, () -> {
            if (!move.isChecked()) installImages(items, false);
            else {
                ChoiceSheet confirm = new ChoiceSheet(text(Message.IMPORT_SELECTED));
                confirm.note(text(Message.MOVE_WARNING), PAPER);
                confirm.row(text(Message.MOVE_ACCEPT), true, () -> installImages(items, true));
                confirm.row(text(Message.BACK_SELECTION), false, () -> previewImages(items));
                confirm.show();
            }
        });
        Runnable refresh = () -> {
            long required = 0;
            int count = 0;
            for (Candidate item : items) if (item.selected) {
                count++;
                if (!item.sameFolder && !(move.isChecked() && item.local != null))
                    required += Math.min(item.size, Long.MAX_VALUE - required);
            }
            long free = SHARED_STORAGE.getUsableSpace();
            space.setText(text(required > free ? Message.SPACE_LOW : Message.BATCH_SPACE,
                    sizeText(required), sizeText(free)));
            accept.setEnabled(count > 0 && required <= free);
            accept.setAlpha(accept.isEnabled() ? 1f : .45f);
        };
        for (int i = 0; i < items.size(); i++) {
            Candidate item = items.get(i);
            choices.get(i).setOnCheckedChangeListener((v, checked) -> {
                item.selected = checked;
                if (checked) for (int j = 0; j < items.size(); j++) {
                    Candidate other = items.get(j);
                    if (other != item && other.title == item.title) choices.get(j).setChecked(false);
                }
                refresh.run();
            });
        }
        move.setOnCheckedChangeListener((v, checked) -> refresh.run());
        refresh.run();
        sheet.show();
    }

    private void installImages(List<Candidate> items, boolean move) {
        runBatch(() -> {
            List<String> report = new ArrayList<>();
            GameTitle first = null;
            int total = (int) items.stream().filter(c -> c.selected).count();
            for (Candidate item : items) {
                if (!item.selected) continue;
                GameTitle title = item.title;
                int index = report.size() + 1;
                try {
                    int[] last = {-1};
                    update(Message.BATCH_PROGRESS, index, total, title.name(), 0);
                    Path local = move || item.sameFolder ? item.local : null;
                    var result = ImageTransfer.place(title.folder().toPath(), item.name, local, item.size,
                            () -> getContentResolver().openInputStream(item.uri),
                            file -> validateGameImage(file, title), bytes -> {
                                int percent = (int)Math.min(100, bytes * 100.0 / Math.max(1, item.size));
                                if (last[0] != percent) update(Message.BATCH_PROGRESS, index, total, title.name(), percent);
                                last[0] = percent;
                            });
                    String name = result.image().getFileName().toString();
                    launcherPreferences.edit().putString(title.imageKey, name).apply();
                    if (first == null) first = title;
                    report.add(title.name() + " · " + name + "\n" + text(result.removeOriginal()
                            ? Message.COPY_OK : Message.IMAGE_READY));
                } catch (ImageTransfer.NoSpace e) {
                    report.add(item.name + "\n" + text(Message.SPACE_LOW, sizeText(e.required), sizeText(e.available)));
                } catch (IOException | RuntimeException | LinkageError e) {
                    report.add(item.name + "\n" + text(Message.IMAGE_IMPORT_ERROR));
                }
            }
            GameTitle selected = first;
            return () -> {
                if (selected != null) {
                    game = selected;
                    launcherPreferences.edit().putString(PREF_GAME, game.name()).apply();
                    theme = restoreTheme();
                    applySelectedTheme(true);
                    status.setBackground(glass());
                    showSection(Section.HOME, 0, false);
                }
                ChoiceSheet summary = new ChoiceSheet(text(Message.ADD_GAMES));
                for (String line : report) summary.note(line, PAPER);
                summary.show();
            };
        });
    }

    private void chooseGameImage() {
        if (compiling || importing || !allowStorage()) return;
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        // File providers often report disc images as application/octet-stream
        // or assign their own MIME type. Validate the selected file ourselves.
        picker.setType("*/*");
        picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        GameTitle title = game;
        File folder = title.folder();
        if (folder.isDirectory()) {
            String relative = SHARED_STORAGE.toPath().relativize(folder.toPath()).toString();
            picker.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                    DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:" + relative));
        }
        try {
            startActivityForResult(picker, title.imageRequest);
        } catch (ActivityNotFoundException e) {
            update(Message.NO_FILE_MANAGER);
        }
    }

    private Path localGameImage(Uri uri) {
        if (!DocumentsContract.isDocumentUri(this, uri)) return null;
        final String authority = uri.getAuthority();
        try {
            Path primary = Environment.getExternalStorageDirectory().toPath().toRealPath();
            String id = DocumentsContract.getDocumentId(uri);
            Path candidate;
            if ("com.android.externalstorage.documents".equals(authority) && id.startsWith("primary:"))
                candidate = primary.resolve(id.substring("primary:".length()));
            else if ("com.android.providers.downloads.documents".equals(authority) && id.startsWith("raw:"))
                candidate = java.nio.file.Paths.get(id.substring("raw:".length()));
            else
                return null;
            Path local = candidate.toRealPath();
            return local.startsWith(primary) && Files.isRegularFile(local) && Files.isReadable(local) ? local : null;
        } catch (IOException | IllegalArgumentException | SecurityException e) {
            return null;
        }
    }

    private static Message imageStatus(byte[] executable, GameTitle title)
            throws java.security.NoSuchAlgorithmException {
        if (executable == null) return Message.BAD_IMAGE;
        return switch (title) {
            case THUG2 -> XBE_SHA256.equals(digest(executable)) ? Message.IMAGE_READY : Message.WRONG_IMAGE;
            case THAW -> THAW_XBE_SHA256.equals(digest(executable)) ? Message.IMAGE_READY : Message.WRONG_IMAGE;
            case THPS3 -> THPS3_XBE_SHA256.equals(digest(executable)) ? Message.IMAGE_READY : Message.WRONG_IMAGE;
            case THPS4 -> isThps4(executable) ? Message.IMAGE_READY : Message.THPS4_WRONG_VERSION;
            case THUG -> switch (ThugXboxRevision.identify(executable)) {
                case SAMPLE_REVISION -> Message.THUG_VERIFIED;
                case UNDERGROUND -> Message.THUG_RECOGNIZED;
                case OTHER_GAME -> Message.THUG_WRONG_GAME;
            };
        };
    }

    private void validateGameImage(Path path, GameTitle title) throws IOException {
        try {
            byte[] executable = XboxImage.readExecutable(path);
            Message result = imageStatus(executable, title);
            if (result == Message.THUG_RECOGNIZED && executable != null)
                throw new LaunchIssue(Message.THUG_UNSUPPORTED_HASH, digest(executable));
            if (!acceptedImageStatus(result)) throw new LaunchIssue(result);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    private static boolean acceptedImageStatus(Message status) {
        return status == Message.IMAGE_READY || status == Message.THUG_VERIFIED;
    }

    private static Message checkGameImage(Path path, GameTitle title)
            throws java.security.NoSuchAlgorithmException {
        return imageStatus(XboxImage.readExecutable(path), title);
    }

    private boolean removeOriginalImage(Uri uri) {
        try {
            return DocumentsContract.isDocumentUri(this, uri) &&
                    DocumentsContract.deleteDocument(getContentResolver(), uri);
        } catch (java.io.FileNotFoundException | IllegalArgumentException | SecurityException |
                 UnsupportedOperationException e) {
            return false;
        }
    }

    private void importGameImage(Uri uri, GameTitle title) {
        importing = true;
        if (start != null) start.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        update(switch (title) {
            case THUG2 -> Message.IMAGE_IMPORTING;
            case THPS4 -> Message.THPS4_IMPORTING;
            case THUG -> Message.THUG_IMPORTING;
            case THAW -> Message.THAW_IMPORTING;
            case THPS3 -> Message.THPS3_IMPORTING;
        });
        new Thread(() -> {
            try {
                String name = null;
                long length = -1;
                try (var row = getContentResolver().query(uri,
                        new String[]{android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE},
                        null, null, null)) {
                    if (row != null && row.moveToFirst()) {
                        int displayName = row.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                        int sizeColumn = row.getColumnIndex(android.provider.OpenableColumns.SIZE);
                        if (displayName >= 0) name = row.getString(displayName);
                        if (sizeColumn >= 0 && !row.isNull(sizeColumn)) length = row.getLong(sizeColumn);
                    }
                }
                if (name == null || !ImageTransfer.hasImageExtension(name))
                    throw new LaunchIssue(Message.IMAGE_EXTENSION);
                final long size = length;
                final int[] lastPercent = {-1};
                Path target = title.folder().toPath();
                var installed = ImageTransfer.place(target, name, localGameImage(uri), size,
                        () -> getContentResolver().openInputStream(uri), path -> validateGameImage(path, title), copied -> {
                            if (size <= 0) return;
                            int percent = (int) Math.min(100, 100.0 * copied / size);
                            if (percent == lastPercent[0]) return;
                            lastPercent[0] = percent;
                            update(Message.IMAGE_PROGRESS, percent);
                        });

                final String installedName = installed.image().getFileName().toString();
                launcherPreferences.edit().putString(title.imageKey, installedName).apply();
                boolean copiedOnly = installed.removeOriginal() && !removeOriginalImage(uri);
                runOnUiThread(() -> {
                    if (section == Section.HOME && xbeStatus != null && !isDestroyed()) refreshFileStatus();
                });
                update(copiedOnly ? Message.IMAGE_COPIED : Message.IMAGE_IMPORTED, installedName);
            } catch (LaunchIssue e) {
                update(e.message, e.args);
            } catch (ImageTransfer.NoSpace e) {
                update(Message.SPACE_LOW, sizeText(e.required), sizeText(e.available));
            } catch (IOException | IllegalArgumentException | SecurityException | LinkageError e) {
                android.util.Log.w("THUG2", "Image import failed", e);
                update(Message.IMAGE_IMPORT_ERROR);
            } finally {
                runOnUiThread(() -> {
                    importing = false;
                    if (start != null) start.setEnabled(!compiling);
                    if (modList != null) refreshMods();
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }
        }, "thug2-image-import").start();
    }

    private void refreshImageStatus(int request, boolean access) {
        GameTitle title = game;
        dataStatus.setText(text(title == GameTitle.THPS3 ? Message.THPS3_HINT : title == GameTitle.THAW ? Message.THAW_HINT : title == GameTitle.THUG ? Message.THUG_HINT : Message.IMAGE_HINT));
        if (!access) {
            fileLine(xbeStatus, "ISO / XISO", Message.NEEDS_FILE_ACCESS, false);
            return;
        }
        File image = selectedImage(title);
        if (image == null) {
            fileLine(xbeStatus, "ISO / XISO", launcherPreferences.getString(title.imageKey, "").isEmpty() ? Message.CHOOSE_IMAGE : Message.MISSING, false);
            return;
        }
        fileLine(xbeStatus, image.getName(), Message.CHECKING, false);
        new Thread(() -> {
            Message result;
            try {
                result = checkGameImage(image.toPath(), title);
            } catch (java.security.NoSuchAlgorithmException | LinkageError e) {
                result = Message.UNREADABLE;
            }
            final Message verified = result;
            runOnUiThread(() -> {
                if (request == fileCheck && section == Section.HOME && xbeStatus != null && !isDestroyed())
                    fileLine(xbeStatus, image.getName(), verified, acceptedImageStatus(verified));
            });
        }, "thug2-image-check").start();
    }

    private void refreshFileStatus() {
        int request = ++fileCheck;
        boolean access = hasStorage();
        boolean preserved = access && GameStorage.hasLegacyData(SHARED_STORAGE, game.name());
        storageNotice.setVisibility(preserved ? View.VISIBLE : View.GONE);
        if (preserved) storageNotice.setText(text(Message.LEGACY_FOLDER, game.name()));
        accessButton.setVisibility(access ? View.GONE : View.VISIBLE);
        if (game == GameTitle.THPS4) {
            refreshThps4Status(access);
            if (wide() && dataStatus.length() == 0 && access) {
                dataStatus.setText(text(Message.THPS4_HINT));
                dataStatus.setVisibility(View.VISIBLE);
            }
            return;
        }
        refreshImageStatus(request, access);
    }

    private List<Thps4Files.Source> thps4Sources() {
        List<Thps4Files.Source> candidates = Thps4Files.findInPrimaryFolder(THPS4_FOLDER);
        String selected = launcherPreferences.getString(PREF_THPS4_IMAGE, "");
        for (int i = 0; i < candidates.size(); i++) {
            var candidate = candidates.get(i);
            if (candidate.image() != null && candidate.directory().equals(THPS4_FOLDER)
                    && candidate.image().getName().equals(selected)) {
                candidates.remove(i);
                candidates.add(0, candidate);
                break;
            }
        }
        return candidates;
    }

    private void refreshThps4Status(boolean access) {
        start.setText(text(Message.THPS4_OPEN));
        List<Thps4Files.Source> candidates = access ? thps4Sources() : List.of();
        Message files;
        if (!access) files = Message.THPS4_ACCESS_REQUIRED;
        else if (candidates.isEmpty()) files = Message.THPS4_FILES_MISSING;
        else files = candidates.get(0).image() == null ? Message.THPS4_EXTRACTED_FOUND : Message.THPS4_ISO_FOUND;
        xbeStatus.setText(text(files));
        xbeStatus.setTextColor(candidates.isEmpty() ? PAPER : 0xFFC2DEA3);
        dataStatus.setText(!candidates.isEmpty() && candidates.get(0).image() != null
                ? candidates.get(0).image().getName() : "");
        dataStatus.setVisibility(dataStatus.length() == 0 ? View.GONE : View.VISIBLE);
    }

    private static boolean isThps4(byte[] executable) throws java.security.NoSuchAlgorithmException {
        return THPS4_XBE_SHA1.equals(hexDigest(MessageDigest.getInstance("SHA-1").digest(executable)));
    }

    private Intent prepareThps4() throws Exception {
        List<Thps4Files.Source> candidates = thps4Sources();
        if (candidates.isEmpty()) {
            THPS4_FOLDER.mkdirs();
            throw new LaunchIssue(Message.THPS4_FILES_MISSING);
        }
        for (Thps4Files.Source source : candidates) {
            byte[] xbe;
            try {
                if (source.image() != null) {
                    xbe = XboxImage.readExecutable(source.image().toPath());
                } else {
                    Path executable = source.executable().toPath();
                    if (Files.size(executable) > 16L * 1024 * 1024) continue;
                    xbe = Files.readAllBytes(executable);
                }
            } catch (IOException e) {
                continue;
            }
            if (xbe == null || !isThps4(xbe)) continue;
            ensureCompiled(xbe, GameTitle.THPS4);
            return new Intent(this, Thps4Activity.class)
                    .putExtra(EXTRA_PRESET, preset.id)
                    .putExtra(EXTRA_RENDER, renderScale)
                    .putExtra(Thps4Activity.DIRECTORY, source.directory().getAbsolutePath())
                    .putExtra(Thps4Activity.EXECUTABLE, source.executable() == null ? "" : source.executable().getAbsolutePath())
                    .putExtra(EXTRA_GAME_IMAGE, source.image() == null ? "" : source.image().getAbsolutePath());
        }
        throw new LaunchIssue(Message.THPS4_WRONG_VERSION);
    }

    private void fileLine(TextView label, String name, Message value, boolean ready) {
        if (wide() && label == xbeStatus)
            dataStatus.setVisibility(ready || value == Message.CHECKING || !hasStorage() ? View.GONE : View.VISIBLE);
        label.setText(name + "   " + text(value));
        label.setTextColor(ready ? 0xFFC2DEA3 : PAPER);
    }

    private boolean prepareStorage() {
        try {
            GameStorage.prepare(SHARED_STORAGE);
            return true;
        } catch (IOException | SecurityException e) {
            android.util.Log.w("THXC", "Could not prepare game folders", e);
            return false;
        }
    }

    private boolean hasStorage() {
        return Build.VERSION.SDK_INT >= 30 ? Environment.isExternalStorageManager()
                : checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private void addRow(LinearLayout parent, View view, int margin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = landscape ? Math.min(margin, dp(7)) : margin;
        parent.addView(view, params);
    }

    private boolean allowStorage() {
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
            } catch (ActivityNotFoundException e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
            update(Message.STORAGE);
            return false;
        }
        if (Build.VERSION.SDK_INT == 29 &&
                checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            return false;
        }
        if (!prepareStorage()) {
            update(Message.STORAGE_FOLDERS_ERROR);
            return false;
        }
        return true;
    }

    private void startGame() {
        if (compiling || importing || !allowStorage()) return;
        GameTitle title = game;
        update(null);
        compiling = true;
        if (start != null) start.setEnabled(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        File image = title == GameTitle.THPS4 ? null : selectedImage(title);
        new Thread(() -> {
            try {
                Intent launch = switch (title) {
                    case THUG2 -> prepareThug2(image);
                    case THPS4 -> prepareThps4();
                    case THUG -> prepareThug(image);
                    case THAW -> prepareThaw(image);
                    case THPS3 -> prepareThps3(image);
                };
                runOnUiThread(() -> {
                    if (!isDestroyed()) startActivity(launch);
                });
            } catch (LaunchIssue e) {
                update(e.message, e.args);
            } catch (Exception | LinkageError e) {
                update(Message.FAILED, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
            } finally {
                runOnUiThread(() -> {
                    compiling = false;
                    if (start != null) start.setEnabled(!importing);
                    if (modList != null) refreshMods();
                    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                });
            }
        }, "thug2-compiler").start();
    }

    private Intent prepareThug2(File image) throws Exception {
        if (image == null) throw new LaunchIssue(Message.IMAGE_HINT);
        byte[] xbe = XboxImage.readExecutable(image.toPath());
        if (xbe == null) throw new LaunchIssue(Message.BAD_IMAGE);
        if (!XBE_SHA256.equals(digest(xbe))) throw new LaunchIssue(Message.WRONG_IMAGE);
        ensureCompiled(xbe, GameTitle.THUG2);
        return new Intent(this, MainActivity.class)
                .putExtra(EXTRA_GAME_IMAGE, image.getAbsolutePath())
                .putExtra(EXTRA_PRESET, preset.id)
                .putExtra(EXTRA_RENDER, renderScale)
                .putExtra(EXTRA_MODS, modsMode(GameTitle.THUG2));
    }

    private Intent prepareThug(File image) throws Exception {
        if (image == null) throw new LaunchIssue(Message.THUG_HINT);
        byte[] xbe = XboxImage.readExecutable(image.toPath());
        Message status = imageStatus(xbe, GameTitle.THUG);
        if (status != Message.THUG_VERIFIED) throw new LaunchIssue(status);
        ensureCompiled(xbe, GameTitle.THUG);
        return new Intent(this, ThugActivity.class)
                .putExtra(EXTRA_GAME_IMAGE, image.getAbsolutePath())
                .putExtra(EXTRA_PRESET, preset.id)
                .putExtra(EXTRA_RENDER, renderScale)
                .putExtra(EXTRA_MODS, modsMode(GameTitle.THUG));
    }

    private Intent prepareThps3(File image) throws Exception {
        if (image == null) throw new LaunchIssue(Message.THPS3_HINT);
        byte[] xbe = XboxImage.readExecutable(image.toPath());
        if (xbe == null) throw new LaunchIssue(Message.BAD_IMAGE);
        if (!THPS3_XBE_SHA256.equals(digest(xbe))) throw new LaunchIssue(Message.WRONG_IMAGE);
        ensureCompiled(xbe, GameTitle.THPS3);
        return new Intent(this, Thps3Activity.class)
                .putExtra(EXTRA_PRESET, preset.id)
                .putExtra(EXTRA_RENDER, renderScale)
                .putExtra("russian", language == Language.RU)
                .putExtra(EXTRA_GAME_IMAGE, image.getAbsolutePath());
    }

    private Intent prepareThaw(File image) throws Exception {
        if (image == null) throw new LaunchIssue(Message.THAW_HINT);
        byte[] xbe = XboxImage.readExecutable(image.toPath());
        if (xbe == null) throw new LaunchIssue(Message.BAD_IMAGE);
        if (!THAW_XBE_SHA256.equals(digest(xbe))) throw new LaunchIssue(Message.WRONG_IMAGE);
        ensureCompiled(xbe, GameTitle.THAW);
        return new Intent(this, ThawActivity.class)
                .putExtra(EXTRA_GAME_IMAGE, image.getAbsolutePath())
                .putExtra(EXTRA_PRESET, preset.id)
                .putExtra(EXTRA_RENDER, renderScale)
                .putExtra(EXTRA_MODS, modsMode(GameTitle.THAW));
    }

    private void update(Message message, Object... args) {
        runOnUiThread(() -> {
            currentStatus = message;
            statusArgs = args;
            renderStatus();
        });
    }

    private void ensureCompiled(byte[] xbe, GameTitle title) throws Exception {
        Path files = getFilesDir().toPath();
        String identity = title.name().toLowerCase(java.util.Locale.ROOT);
        if (title != GameTitle.THUG2) files = Files.createDirectories(files.resolve(identity));
        String libraryName = "lib" + identity + "_guest.so";
        String hostLibrary = title == GameTitle.THUG2 ? "libmain.so" : "lib" + identity + "_host.so";
        String config = switch (title) {
            case THUG2 -> "config/game.toml";
            case THPS4 -> "config/thps4.toml";
            case THUG -> "config/thug-bringup.toml";
            case THAW -> "config/thaw-bringup.toml";
            case THPS3 -> "config/thps3-bringup.toml";
        };
        int partitions = title == GameTitle.THPS4 ? 128 : 64;
        Path nativeDir = new File(getApplicationInfo().nativeLibraryDir).toPath();
        Path library = files.resolve(libraryName);
        Path stamp = files.resolve("guest-version.txt");
        String version = digest(nativeDir.resolve(hostLibrary)) + digest(nativeDir.resolve("libthug2_translate.so"))
                + digest(xbe);
        if (title != GameTitle.THUG2) {
            try (InputStream input = getAssets().open("compiler/" + config)) {
                version += digest(input);
            }
        }
        if (title == GameTitle.THUG) {
            try (InputStream input = getAssets().open("compiler/config/xdk/5659/layout.toml")) {
                version += digest(input);
            }
        }
        if (title == GameTitle.THAW) {
            try (InputStream input = getAssets().open("compiler/config/xdk/5849/layout.toml")) {
                version += digest(input);
            }
        }
        try (var lockChannel = java.nio.channels.FileChannel.open(files.resolve("compile.lock"),
                java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
            var lock = lockChannel.tryLock();
            if (lock == null) throw new LaunchIssue(Message.COMPILER_BUSY);
            try (lock) {
                if (Files.isRegularFile(library) && Files.isRegularFile(stamp)
                        && version.equals(new String(Files.readAllBytes(stamp), java.nio.charset.StandardCharsets.UTF_8))) return;
                long available = files.toFile().getUsableSpace();
                if (available < COMPILE_SPACE)
                    throw new LaunchIssue(Message.SPACE_LOW, sizeText(COMPILE_SPACE), sizeText(available));
                Files.deleteIfExists(stamp);
                Path work = Files.createDirectories(files.resolve("compile"));
                Path log = work.resolve("compiler.log");
                Files.deleteIfExists(log);
                copyAssetTree("compiler/config", work.resolve("config"));
                copyAssetTree("compiler/include", work.resolve("include"));
                copyAssetTree("compiler/arm64-v8a/libunwind.a", work.resolve("libunwind.a"));

                update(Message.TRANSLATE);
                Path copy = work.resolve("default.xbe");
                try {
                    Files.write(copy, xbe);
                    run(work, nativeDir, log, "libthug2_translate.so", config,
                            copy.toString(), "generated", "--xdk", "config/xdk");
                } finally {
                    Files.deleteIfExists(copy);
                }

                List<String> sources = new ArrayList<>();
                sources.add("x86_func_mapping.cpp");
                for (int i = 0; i < partitions; i++) sources.add("x86_recomp." + i + ".cpp");
                compile(work, nativeDir, log, sources);
                Path staged = work.resolve(libraryName);
                update(Message.LINK);
                run(work, nativeDir, log, "libprobe_lld.so", "-flavor", "gnu", "-shared",
                        "-soname", libraryName, "-z", "max-page-size=16384", "-z", "now", "-z", "relro",
                        "--hash-style=gnu", "--eh-frame-hdr", "--no-as-needed",
                        nativeDir.resolve(hostLibrary).toString(), "@objects.rsp", "libunwind.a",
                        "-o", staged.toString());
                Files.move(staged, library, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                Files.write(stamp, version.getBytes(java.nio.charset.StandardCharsets.UTF_8));
                update(Message.STARTING);
            }
        }
    }

    private void compile(Path work, Path nativeDir, Path log, List<String> sources) throws Exception {
        var workers = Executors.newFixedThreadPool(2);
        var completion = new java.util.concurrent.ExecutorCompletionService<Void>(workers);
        List<String> objectFiles = new ArrayList<>();
        Files.createDirectories(work.resolve("obj"));
        try {
            for (String source : sources) {
                String object = "obj/" + source + ".o";
                objectFiles.add(object);
                completion.submit(() -> {
                    run(work, nativeDir, log, "libprobe_clang.so", "-cc1", "-triple", "aarch64-linux-android29",
                            "-target-feature", "+neon", "-target-feature", "-outline-atomics",
                            "-emit-obj", "-std=c++20", "-O2", "-mrelocation-model", "pic", "-pic-level", "2",
                            "-funwind-tables=2", "-relaxed-aliasing", "-fcxx-exceptions", "-fexceptions",
                            "-nostdsysteminc", "-nobuiltininc", "-Iinclude", "-isystem", "include/freestanding",
                            "-w", "-x", "c++", "generated/" + source, "-o", object);
                    return null;
                });
            }
            for (int i = 1; i <= sources.size(); i++) {
                completion.take().get();
                update(Message.COMPILE, i, sources.size());
            }
        } finally {
            workers.shutdownNow();
            workers.awaitTermination(15, java.util.concurrent.TimeUnit.SECONDS);
        }
        Files.write(work.resolve("objects.rsp"), objectFiles);
    }

    private void copyAssetTree(String name, Path to) throws IOException {
        String[] children = getAssets().list(name);
        if (children != null && children.length != 0) {
            Files.createDirectories(to);
            for (String child : children) copyAssetTree(name + "/" + child, to.resolve(child));
            return;
        }
        try (InputStream input = getAssets().open(name)) {
            Files.createDirectories(to.getParent());
            Files.copy(input, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static String digest(Path file) throws IOException, java.security.NoSuchAlgorithmException {
        try (InputStream stream = Files.newInputStream(file)) {
            return digest(stream);
        }
    }

    private static String digest(InputStream stream) throws IOException, java.security.NoSuchAlgorithmException {
        MessageDigest sha = MessageDigest.getInstance("SHA-256");
        byte[] buf = new byte[65536];
        for (int size; (size = stream.read(buf)) != -1;) sha.update(buf, 0, size);
        return hexDigest(sha.digest());
    }

    private static String digest(byte[] bytes) throws java.security.NoSuchAlgorithmException {
        return hexDigest(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static String hexDigest(byte[] bytes) {
        StringBuilder result = new StringBuilder(64);
        for (byte value : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 255));
        return result.toString();
    }

    private static void run(Path work, Path nativeDir, Path log, String command, String... args)
            throws IOException, InterruptedException {
        List<String> arguments = new ArrayList<>();
        arguments.add(nativeDir.resolve(command).toString());
        arguments.addAll(java.util.Arrays.asList(args));
        ProcessBuilder builder = new ProcessBuilder(arguments).directory(work.toFile());
        builder.environment().put("LD_LIBRARY_PATH", nativeDir.toString());
        builder.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.appendTo(log.toFile()));
        Process process = builder.start();
        try {
            int code = process.waitFor();
            if (code != 0) {
                List<String> lines = Files.readAllLines(log);
                String detail = String.join("\n", lines.subList(Math.max(0, lines.size() - 6), lines.size()));
                throw new IOException(command + " (" + code + ")\n" + detail);
            }
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
    }
}
