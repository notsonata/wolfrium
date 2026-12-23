package org.wolfnative.sample;

/** Why a plugin could not be installed or read; {@link #getMessage} is written for the player. */
public final class PluginException extends Exception {
    public enum Kind { BAD_ZIP, UNSAFE_PATH, DUPLICATE, NO_MANIFEST, BAD_MANIFEST, BAD_ID, TOO_MANY_FILES, TOO_BIG, NO_SPACE, STORAGE }

    public final Kind kind;

    PluginException(Kind kind, String detail) { this(kind, detail, null); }
    PluginException(Kind kind, String detail, Throwable cause) {
        super(text(kind) + (detail == null || detail.isEmpty() ? "" : "\n\n" + detail), cause);
        this.kind = kind;
    }

    private static String text(Kind kind) {
        switch (kind) {
            case BAD_ZIP: return AppLanguage.tr("El archivo no es un .zip válido o está dañado.", "This file is not a valid .zip, or it is damaged.");
            case UNSAFE_PATH: return AppLanguage.tr("El .zip contiene una ruta no permitida (fuera de la carpeta del plugin).", "The .zip has a path that is not allowed (outside the plugin's folder).");
            case DUPLICATE: return AppLanguage.tr("El .zip contiene dos veces el mismo archivo.", "The .zip has the same file twice.");
            case NO_MANIFEST: return AppLanguage.tr("El .zip no es un plugin de Wolfrium: falta plugin.json en la raíz o en su única carpeta.", "This .zip is not a Wolfrium plugin: plugin.json is missing from its root or its only folder.");
            case BAD_MANIFEST: return AppLanguage.tr("No se pudo leer plugin.json.", "plugin.json could not be read.");
            case BAD_ID: return AppLanguage.tr("El «id» de plugin.json no es válido: usa de 1 a 64 letras minúsculas, números, puntos, guiones o guiones bajos.", "The \"id\" in plugin.json is not valid: use 1 to 64 lowercase letters, digits, dots, hyphens or underscores.");
            case TOO_MANY_FILES: return AppLanguage.tr("El plugin tiene demasiados archivos.", "The plugin has too many files.");
            case TOO_BIG: return AppLanguage.tr("El plugin es demasiado grande.", "The plugin is too big.");
            case NO_SPACE: return AppLanguage.tr("No hay espacio suficiente para instalar el plugin.", "There is not enough free space to install the plugin.");
            default: return AppLanguage.tr("No se pudieron guardar los archivos del plugin.", "The plugin's files could not be saved.");
        }
    }
}
