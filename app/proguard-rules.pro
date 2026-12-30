# Règles R8 de Bae Cuisine. R8 n'est PAS activé : isMinifyEnabled ne vaut vrai qu'avec -Pbae.r8=true
# (build.gradle.kts), tant qu'il n'a pas été essayé sur un robot (Android 6).

# Premier essai : réduire et optimiser sans renommer. Les noms de classes restent lisibles dans le journal
# (gestionnaire de plantages, WebControl.lastErrors qui utilise e.javaClass.name) et rien de ce qui passe par un nom ne casse.
-dontobfuscate
-keepattributes SourceFile,LineNumberTable

# Énumérations relues par leur nom (valueOf) :
#   - écrites dans la base SQLite des recettes (RecipeSource) ;
#   - passées entre le processus de l'interface et :machine (Ipc, MachineClient : JobKind, Accessory, EventType) ;
#   - dans les instantanés machine (Snapshot : JobState, JobKind, LinkState).
# Garder valueOf/values et les noms des constantes, pour l'appli et pour core.
-keepclassmembers enum app.toque.** {
    <fields>;
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# Composants du manifeste (activité, services, récepteurs, Application) : gardés d'office par les règles d'AAPT.
# MachineService crée NotificationChannel par réflexion : classe du système, rien à garder côté appli.
# Updater lance « am start -n app.toque/<MainActivity::class.java.name> » : nom gardé par le manifeste.
