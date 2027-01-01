#!/usr/bin/env python3
"""Check all shipped classes, including inactive legacy code; not the official Hub verifier."""
from pathlib import Path
import re
import subprocess
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com/soulrend/"
RETIRED = {"RuleEngine", "PluginConfigResponse", "LevelRules", "TileNotes", "DropSource", "DuplicateInference", "ActivityStats", "ChatCredits", "Clipboards", "PersonalBestParser", "PersonalBests", "RaidGates"}
REQUIRED = {
    "META-INF/LICENSE-Anvil.txt",
    "META-INF/LICENSE-PropHunt.txt",
    PACKAGE + "SoulrendPlugin.class",
    PACKAGE + "version.txt",
    PACKAGE + "sidebar_icon.png",
    *(PACKAGE + "events/" + name + ".png" for name in ("classic_bingo", "lower_the_better", "hide_seek", "prop_hunt")),
    # The website's own pictures of the props in PropCatalog.
    *(PACKAGE + "props/" + name + ".png" for name in (
        "anchor", "anvil", "apple_basket", "armour", "barrel", "basket", "beehive", "bell", "bench",
        "bird_bath", "bookcase", "boulder", "boxes", "broom", "bucket", "bullrushes", "chopping_block", "cabbage",
        "cactus", "cactus_cluster", "candles", "cart", "cauldron", "chair", "chest", "clay_pot", "crate",
        "crates", "dairy_churn", "daisies", "dead_bush", "dead_tree", "drawers", "evergreen", "fern",
        "fish_barrel", "flowers", "fountain", "fungus", "globe", "grave_marker", "gravestone", "hat_stand",
        "hay_bale", "hollow_log", "log_pile", "mannequin", "market_stall", "mushrooms", "plant",
        "potted_fern", "potted_flower", "potted_plant", "rock", "rocking_chair", "sack", "sacks", "scarecrow",
        "signpost", "skeleton", "stone_bench", "spinning_wheel", "stacked_barrels", "statue", "stepladder",
        "stool", "sunflower", "table", "tall_mushroom", "thistle", "torch", "training_dummy", "tree",
        "tree_stump", "tulips", "urn", "vine_pot", "wardrobe", "well", "wheelbarrow",
    )),
    *(PACKAGE + "sounds/" + name for name in (
        "soulrend-teammate-progress.wav", "soulrend-personal-progress.wav",
        "soulrend-bingo-complete.wav", "soulrend-team-bingo-complete.wav",
        "soulrend-mission-unlocked.wav",
        "soulrend-secret-unlocked.wav", "soulrend-final-unlocked.wav",
        "soulrend-bingo-start.wav", "soulrend-bingo-end.wav",
        "soulrend-attempt-start.wav", "soulrend-attempt-stopped.wav",
        "soulrend-personal-best.wav", "soulrend-event-record.wav", "soulrend-time-nearly-up.wav",
        "soulrend-countdown-tick.wav", "soulrend-round-start.wav", "soulrend-found.wav",
        "soulrend-new-round.wav", "soulrend-hiding-start.wav", "soulrend-hint.wav",
        "soulrend-you-were-found.wav", "soulrend-wrong-guess.wav", "soulrend-last-hider.wav",
        "soulrend-round-over.wav", "soulrend-welcome-back.wav", "soulrend-cheer.wav",
        "soulrend-needed-item.wav")),
}
# Every shipped non-class entry must be explicitly reviewed, and match source bytes.
RESOURCES = (REQUIRED - {PACKAGE + "SoulrendPlugin.class"}) | {
    PACKAGE + "chat-patterns.json",
    PACKAGE + "sounds/README.md",
}
# Match resolved constant-pool member references, including lambda method handles.
# Byte arrays, in-memory streams and IOException are not filesystem access.
CLASS_DENY = re.compile(
    r"^(?:java/lang/reflect/|java/lang/management/|com/sun/jna/|sun/misc/Unsafe$|"
    r"jdk/internal/misc/Unsafe$|java/lang/(?:Runtime|ProcessBuilder|ClassLoader)$|"
    r"java/awt/(?:Robot|KeyboardFocusManager)$|java/net/(?:HttpURLConnection|URLClassLoader)$|"
    r"java/net/(?:Socket|ServerSocket|DatagramSocket)$|com/sun/net/httpserver/|"
    r"net/runelite/client/util/Filepath\$Unchecked$|java/net/http/HttpClient$|java/io/(?:File|FileInputStream|FileOutputStream|FileReader|FileWriter|"
    r"RandomAccessFile|ObjectInputStream|ObjectOutputStream)$|java/nio/file/Files$)"
)
MEMBER_DENY = re.compile(
    r"^(?:java/lang/System\.getenv|java/lang/Thread\.(?:sleep|interrupt)|java/util/concurrent/TimeUnit\.sleep|"
    r"java/lang/Class\.(?:forName|getDeclaredMethods?|getDeclaredFields?|getDeclaredConstructors?|newInstance)|"
    r"java/awt/Desktop\.(?:open|browse)|net/runelite/client/util/LinkBrowser\.open|"
    r"net/runelite/api/Client\.(?:menuAction|hopToWorld|runScript|setVarbit|setVarp|setVarcIntValue|setVarcStrValue)|"
    r"net/runelite/api/widgets/Widget\.(?:createChild|deleteAllChildren|setOnOpListener)|"
    r"net/runelite/api/ScriptEventBuilder\.setCanSendPackets|"
    r"(?:okhttp3/OkHttpClient|com/google/gson/Gson)\.\"?<init>\"?)$"
)

def main(path):
    errors = []
    with zipfile.ZipFile(path) as jar:
        names = jar.namelist()
        if len(set(names)) != len(names):
            errors.append("Duplicate JAR entries")
        for missing in REQUIRED - set(names):
            errors.append("Missing packaged resource: " + missing)
        if "META-INF/LICENSE-Anvil.txt" in names and jar.read("META-INF/LICENSE-Anvil.txt") != (ROOT / "LICENSE").read_bytes():
            errors.append("Packaged upstream license differs from repository LICENSE")
        packaged_resources = {
            name for name in names
            if not name.endswith(("/", ".class")) and name != "META-INF/MANIFEST.MF"
        }
        for name in sorted(packaged_resources - RESOURCES):
            errors.append("Unexpected packaged resource: " + name)
        for name in sorted(RESOURCES):
            source = ROOT / "src/main/resources" / name
            if name not in packaged_resources or not source.is_file():
                errors.append("Missing reviewed resource: " + name)
            elif jar.read(name) != source.read_bytes():
                errors.append("Packaged resource differs from reviewed source: " + name)
        classes = []
        for name in names:
            if name.endswith(".class"):
                if not name.startswith(PACKAGE) or name.startswith(PACKAGE + "scenario/"):
                    errors.append("Unexpected bundled class: " + name)
                if name.startswith(PACKAGE) and name[len(PACKAGE):-6].split("$", 1)[0] in RETIRED:
                    errors.append("Retired class packaged: " + name)
                classes.append(name[:-6].replace("/", "."))
                header = jar.read(name)[:8]
                if len(header) != 8 or header[:4] != b"\xca\xfe\xba\xbe" or int.from_bytes(header[6:8], "big") > 55:
                    errors.append("Not Java 11 compatible: " + name)
            elif name.startswith(PACKAGE + "scenario/") or name.startswith("scenarios/"):
                errors.append("Unexpected bundled development scenario: " + name)
            elif name.lower().endswith((".jar", ".so", ".dll", ".dylib", ".exe")):
                errors.append("Unexpected bundled executable: " + name)
        if not classes:
            errors.append("No compiled classes")
    # javap is provided by the JDK in CI. It reports actual constant-pool references
    # rather than comments or arbitrary string literals.
    for offset in range(0, len(classes), 50):
        output = subprocess.run(["javap", "-verbose", "-p", "-classpath", str(path),
                                 *classes[offset:offset + 50]], check=True,
                                capture_output=True, text=True).stdout
        current = ""
        for line in output.splitlines():
            if line.startswith("Classfile "):
                current = line.split("!", 1)[-1]
            if not re.match(r"\s*#\d+\s+=\s+(?:Class|Methodref|InterfaceMethodref|Fieldref)\s", line):
                continue
            if "//" not in line:
                continue
            ref = line.split("//", 1)[1].strip().split(":", 1)[0].strip('"')
            owner = ref.rsplit(".", 1)[0] if "." in ref else ref
            if CLASS_DENY.match(owner) or MEMBER_DENY.match(ref):
                errors.append(f"{current}: prohibited reference {ref}")
    if errors:
        print("\n".join(sorted(set(errors))), file=sys.stderr)
        return 1
    print(f"PASS: {len(classes)} compiled classes; Java 11, targeted forbidden references, package isolation and exact reviewed resource bytes")
    return 0

if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit("Usage: check_jar_compliance.py <plugin.jar>")
    sys.exit(main(Path(sys.argv[1]).resolve()))
