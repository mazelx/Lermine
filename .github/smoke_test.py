"""End-to-end check on an emulator: PIN, parent mode, timer, feed, validation, offline playback.

Usage: python3 smoke_test.py path/to/app.apk
"""
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

PKG = "fr.famille.lermine"
OUT = "smoke"
os.makedirs(OUT, exist_ok=True)
step_no = 0


def adb(*args, check=True):
    r = subprocess.run(["adb", *args], capture_output=True, text=True, timeout=120)
    if check and r.returncode != 0:
        raise RuntimeError(f"adb {' '.join(args)} -> {r.stdout} {r.stderr}")
    return r.stdout


def shot(name):
    global step_no
    step_no += 1
    with open(f"{OUT}/{step_no:02d}-{name}.png", "wb") as f:
        f.write(subprocess.run(["adb", "exec-out", "screencap", "-p"], capture_output=True, timeout=60).stdout)


def nodes():
    for _ in range(5):
        adb("shell", "rm", "-f", "/sdcard/ui.xml", check=False)
        out = adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
        xml = adb("shell", "cat", "/sdcard/ui.xml", check=False)
        if xml.strip().startswith("<?xml"):
            root = ET.fromstring(xml)
            result = []
            for n in root.iter("node"):
                m = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", n.get("bounds", ""))
                if not m:
                    continue
                x1, y1, x2, y2 = map(int, m.groups())
                result.append({
                    "text": n.get("text", ""), "desc": n.get("content-desc", ""),
                    "clickable": n.get("clickable") == "true",
                    "box": (x1, y1, x2, y2),
                })
            return result
        print("dump failed:", out.strip())
        time.sleep(1)
    return []


def find(text=None, desc=None, exact=False, ns=None):
    for n in ns if ns is not None else nodes():
        value = n["text"] if text is not None else n["desc"]
        wanted = text if text is not None else desc
        if (value == wanted) if exact else (wanted in value):
            return n
    return None


def wait_for(text=None, desc=None, timeout=60, exact=False):
    end = time.time() + timeout
    while time.time() < end:
        n = find(text, desc, exact)
        if n:
            return n
        time.sleep(1.5)
    shot("echec")
    texts = [x["text"] or x["desc"] for x in nodes() if x["text"] or x["desc"]]
    raise AssertionError(f"Introuvable à l'écran : {text or desc!r}. Visible : {texts}")


def tap(n):
    x1, y1, x2, y2 = n["box"]
    adb("shell", "input", "tap", str((x1 + x2) // 2), str((y1 + y2) // 2))
    time.sleep(0.6)


def tap_text(text, exact=True, timeout=30):
    tap(wait_for(text=text, exact=exact, timeout=timeout))


def screen_size():
    m = re.search(r"(\d+)x(\d+)", adb("shell", "wm", "size"))
    return int(m.group(1)), int(m.group(2))


def scroll_to(text, exact=True):
    w, h = screen_size()
    for _ in range(16):
        n = find(text=text, exact=exact)
        if n:
            return n
        adb("shell", "input", "swipe", str(w // 2), str(h * 3 // 4), str(w // 2), str(h // 4), "400")
        time.sleep(1)
    return wait_for(text=text, exact=exact, timeout=5)


def hide_keyboard():
    if "mInputShown=true" in adb("shell", "dumpsys", "input_method", check=False):
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(1)


def scroll_top():
    w, h = screen_size()
    for _ in range(6):
        adb("shell", "input", "swipe", str(w // 2), str(h // 3), str(w // 2), str(h * 5 // 6), "300")
        time.sleep(0.5)


def type_pin(pin):
    for d in pin:
        tap_text(d)


def media_state():
    out = adb("shell", "dumpsys", "media_session", check=False)
    m = re.search(r"state=PlaybackState \{state=(\d+)", out)
    return int(m.group(1)) if m else None


def no_crash():
    log = adb("logcat", "-d", "-b", "crash", check=False) + adb("logcat", "-d", "*:E", check=False)
    with open(f"{OUT}/logcat.txt", "w") as f:
        f.write(adb("logcat", "-d", check=False))
    crashes = [l for l in log.splitlines() if "AndroidRuntime" in l and f"Process: {PKG}" in l]
    assert not crashes, "Plantage détecté :\n" + "\n".join(crashes)


def main(apk):
    print("Android", adb("shell", "getprop", "ro.build.version.release").strip())
    adb("root", check=False)
    time.sleep(3)
    adb("wait-for-device")
    adb("logcat", "-c", check=False)
    adb("install", "-r", apk)
    adb("shell", "svc", "wifi", "enable", check=False)
    adb("shell", "svc", "data", "disable", check=False)
    time.sleep(5)
    print("   réseau :", adb("shell", "dumpsys", "connectivity", check=False).count("WIFI"), "mention(s) Wi-Fi")
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")

    print("1. Premier lancement : choix du code")
    wait_for(text="Choisis un code parent", timeout=90)
    shot("code")
    type_pin("1234")
    wait_for(text="Tape le code une 2e fois")
    type_pin("1234")

    print("2. Mode enfant vide")
    wait_for(text="Pas encore d'histoire")
    shot("enfant-vide")

    print("3. Entrée en mode parent avec le code")
    tap(wait_for(desc="Mode parent", exact=True))
    wait_for(text="Code parent")
    type_pin("9999")
    wait_for(text="Code incorrect")
    type_pin("1234")
    wait_for(text="Minuterie")
    shot("parent")

    print("3b. Onglet Réglages : vérification des mises à jour (GitHub public)")
    tap_text("Réglages")
    # The emulator's network can lag behind boot: use the app's own retry button.
    for attempt in range(4):
        end = time.time() + 30
        while time.time() < end:
            ns = nodes()
            if find(text="· à jour", ns=ns) or find(text="Vérification impossible", ns=ns):
                break
            time.sleep(1.5)
        if find(text="· à jour"):
            break
        print("    pas encore de réseau, nouvel essai")
        time.sleep(10)
        tap_text("Réessayer", timeout=10)
    wait_for(text="· à jour", timeout=30)
    shot("reglages")
    print("3c. Code famille inconnu refusé (Firebase joignable)")
    tap(scroll_to("Code famille (12 caractères)"))
    adb("shell", "input", "text", "ZZZZZZZZZZZZ")
    hide_keyboard()
    answer = None
    for attempt in range(3):
        tap(scroll_to("Relier ce téléphone"))
        end = time.time() + 50
        while time.time() < end and not answer:
            ns = nodes()
            answer = find(text="Code inconnu", ns=ns) or find(text="impossible", ns=ns)
            time.sleep(1.5)
        print("    réponse :", answer and answer["text"])
        if answer and "Code inconnu" in answer["text"]:
            break
        answer = None
        time.sleep(10)
    assert answer, "Le code inconnu n'a pas été refusé"
    shot("code-inconnu")
    hide_keyboard()
    scroll_to("Télécharger aussi en 4G")
    scroll_to("Envoyer le lien")
    tap_text("Prochaine lecture")
    wait_for(text="Minuterie")

    print("4. Minuterie 30 min")
    tap_text("30 min")
    wait_for(text="Il reste 30 min")

    print("5. Onglet Podcasts : ajout d'un flux par adresse, puis Bestioles")
    tap_text("Podcasts")
    wait_for(text="Mes podcasts")
    tap(wait_for(desc="Ajouter un flux RSS", exact=True))
    wait_for(text="Adresse du flux")
    shot("ajout-flux")
    tap_text("Annuler")
    tap(scroll_to("Bestioles"))
    count = wait_for(text=" épisodes", timeout=90)
    print("   ", count["text"])
    shot("flux")

    print("6. Validation = téléchargement")
    tap_text("Valider")
    status = None
    end = time.time() + 240
    while time.time() < end:
        ns = nodes()
        status = find(text="Prête", ns=ns) or find(text="Échec", ns=ns)
        if status:
            break
        time.sleep(3)
    shot("valide")
    assert status and "Prête" in status["text"], f"Téléchargement non terminé : {status and status['text']}"
    print("   ", status["text"])

    print("6b. Deuxième podcast : Les Odyssées")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    wait_for(text="Mes podcasts")
    tap(scroll_to("Les Odyssées"))
    wait_for(text=" épisodes", timeout=90)
    tap_text("Valider")
    status = None
    end = time.time() + 300
    while time.time() < end:
        ns = nodes()
        status = find(text="Prête", ns=ns) or find(text="Échec", ns=ns)
        if status:
            break
        time.sleep(3)
    assert status and "Prête" in status["text"], f"Téléchargement non terminé : {status and status['text']}"
    print("   ", status["text"])

    print("7. Mode avion, liste enfant")
    adb("shell", "svc", "wifi", "disable", check=False)
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    wait_for(text="Mes podcasts")
    tap_text("Prochaine lecture")
    wait_for(text="Histoires validées (2)")
    shot("ce-soir")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")
    wait_for(text="Lermine", exact=True)
    wait_for(text="Bestioles · ")
    wait_for(text="Les Odyssées · ")
    ns = nodes()
    assert find(text="Les Odyssées · ", ns=ns)["box"][1] < find(text="Bestioles · ", ns=ns)["box"][1], \
        "La dernière histoire ajoutée n'est pas en haut"
    shot("liste")

    print("7b. Recherche")
    tap_text("Chercher une histoire")
    adb("shell", "input", "text", "zzzz")
    wait_for(text="Aucune histoire trouvée")
    tap(wait_for(desc="Effacer la recherche", exact=True))
    wait_for(text="Les Odyssées · ")

    print("7c. Filtre par podcast")
    tap_text("Bestioles")
    time.sleep(1)
    assert find(text="Les Odyssées · ") is None, "Le filtre n'a pas masqué Les Odyssées"
    wait_for(text="Bestioles · ")
    shot("filtre")
    tap_text("Bestioles")
    wait_for(text="Les Odyssées · ")

    print("7d. Lecture : mode lecture épuré")
    tap_text("Bestioles · ", exact=False)
    time.sleep(6)
    shot("lecture")
    state = media_state()
    assert state == 3, f"La lecture n'a pas démarré (état {state})"
    ns = nodes()
    assert find(text="Chercher une histoire", ns=ns) is None, "La liste reste visible pendant la lecture"
    assert find(text="Retour aux histoires", ns=ns) is None, "Retour visible pendant la lecture"
    assert find(text="🌙", ns=ns), "Minuterie non affichée"

    print("8. Pause puis retour à la liste")
    tap(wait_for(desc="Pause", exact=True))
    time.sleep(2)
    assert media_state() == 2, f"Pause non prise en compte (état {media_state()})"
    shot("pause")

    print("8b. Presque finie = écoutée, rangée dans « Déjà écoutées »")
    x1, y1, x2, y2 = wait_for(desc="Avancer de 15 secondes", exact=True)["box"]
    x, y = (x1 + x2) // 2, (y1 + y2) // 2
    for _ in range(8):
        adb("shell", f"for i in 1 2 3 4 5 6 7 8 9 10; do input tap {x} {y}; done")
    time.sleep(2)
    shot("fin")
    tap_text("Retour aux histoires")
    wait_for(text="Chercher une histoire")
    wait_for(text="Déjà écoutées (1)")
    ns = nodes()
    assert find(text="Bestioles · ", ns=ns) is None, "L'histoire écoutée reste dans la liste"
    assert find(text="Les Odyssées · ", ns=ns), "L'histoire non écoutée a disparu"
    shot("non-ecoutees")
    tap_text("Déjà écoutées (1)", exact=False)
    wait_for(text="Bestioles · ")
    wait_for(text="✓ Écoutée")
    shot("deja-ecoutees")

    print("9. Suggestions et partage (mode parent)")
    tap(wait_for(desc="Mode parent", exact=True))
    wait_for(text="Code parent")
    type_pin("1234")
    wait_for(text="Minuterie")
    tap_text("Podcasts")
    tap(scroll_to("Une histoire et… Oli"))
    wait_for(text="Des auteurs inventent")
    shot("suggestions")
    tap_text("Réglages")
    tap(scroll_to("Envoyer le lien"))
    # With a single sharing app installed, Android opens it directly instead of the chooser.
    end = time.time() + 20
    while time.time() < end and find(text="Envoyer Lermine") is None and PKG in resumed_activity():
        time.sleep(1)
    print("    partage ouvert :", "menu" if find(text="Envoyer Lermine") else resumed_activity())
    assert find(text="Envoyer Lermine") or PKG not in resumed_activity(), "Le partage ne s'est pas ouvert"
    shot("partage")
    adb("shell", "input", "keyevent", "KEYCODE_BACK")

    print("10. Deuxième enfant et « Qui écoute ? »")
    if PKG not in resumed_activity():
        adb("shell", "am", "start", "-n", f"{PKG}/.MainActivity")
    tap_text("Réglages", timeout=30)
    scroll_top()
    tap(scroll_to("Ajouter un enfant"))
    tap(wait_for(text="Prénom"))
    adb("shell", "input", "text", "Emma")
    time.sleep(1)
    hide_keyboard()
    tap_text("Enregistrer")
    time.sleep(2)
    shot("enfants")
    for _ in range(3):
        hide_keyboard()
        adb("shell", "input", "keyevent", "KEYCODE_BACK")
        time.sleep(2)
        if find(text="Qui écoute ?"):
            break
    wait_for(text="Qui écoute ?")
    wait_for(text="Emma", exact=True)
    shot("qui-ecoute")
    tap_text("Emma")
    wait_for(text="Pas encore d'histoire")
    tap_text("Emma", exact=False)
    wait_for(text="Qui écoute ?")
    tap_text("Mon enfant")
    wait_for(text="Les Odyssées · ")

    # Android Auto: the playback service is offered as a media library to the car.
    services = adb("shell", "dumpsys", "package", PKG, check=False)
    assert "android.media.browse.MediaBrowserService" in services, "Service Android Auto absent"

    no_crash()
    print("Parcours complet réussi.")


def resumed_activity():
    out = adb("shell", "dumpsys", "activity", "activities", check=False)
    m = re.search(r"mResumedActivity: \S+ \S+ (\S+)", out)
    return m.group(1) if m else ""


def find_ci(word):
    for n in nodes():
        if n["text"].strip().lower() == word or n["desc"].strip().lower() == word:
            return n
    return None


def installed_version():
    out = adb("shell", "dumpsys", "package", PKG, check=False)
    m = re.search(r"versionName=(\S+)", out)
    return m.group(1) if m else None


def update_test(old_apk, expected):
    """An old build with the updater finds the published release and installs it."""
    print("Android", adb("shell", "getprop", "ro.build.version.release").strip())
    adb("root", check=False)
    time.sleep(3)
    adb("wait-for-device")
    adb("shell", "svc", "wifi", "enable", check=False)
    adb("shell", "svc", "data", "disable", check=False)
    adb("logcat", "-c", check=False)
    adb("install", "-r", old_apk)
    print("1. Version installée :", installed_version())
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
    wait_for(text="Choisis un code parent", timeout=90)
    type_pin("1234")
    wait_for(text="Tape le code une 2e fois")
    type_pin("1234")
    tap(wait_for(desc="Mode parent", exact=True))
    wait_for(text="Code parent")
    type_pin("1234")

    print("2. Mise à jour proposée (onglet Réglages)")
    tap_text("Réglages", timeout=30)
    found = None
    for attempt in range(4):
        end = time.time() + 30
        while time.time() < end and not found:
            ns = nodes()
            found = find(text="Nouvelle version", ns=ns)
            if found or find(text="Vérification impossible", ns=ns):
                break
            time.sleep(1.5)
        if found:
            break
        print("    pas encore de réseau, nouvel essai")
        time.sleep(10)
        tap_text("Réessayer", timeout=10)
    found = found or wait_for(text="Nouvelle version", timeout=30)
    print("   ", found["text"])
    shot("maj-proposee")
    adb("shell", "appops", "set", PKG, "REQUEST_INSTALL_PACKAGES", "allow", check=False)
    # Android 7: the global "Unknown sources" switch instead of the per-app permission.
    adb("shell", "settings", "put", "secure", "install_non_market_apps", "1", check=False)
    tap_text("Mettre à jour")

    print("3. Confirmation Android")
    end = time.time() + 180
    confirmed = False
    while time.time() < end:
        if installed_version() == expected:
            break
        if not confirmed:
            button = find_ci("install") or find_ci("installer") or find_ci("update") or find_ci("mettre à jour")
            if button and button["box"][1] > 0 and find(text="Nouvelle version") is None:
                shot("maj-confirmation")
                tap(button)
                confirmed = True
        time.sleep(2)
    version = installed_version()
    assert version == expected, f"Version installée {version}, attendue {expected}"
    print("   installée :", version)

    print("4. Données conservées")
    adb("shell", "am", "start", "-W", "-n", f"{PKG}/.MainActivity")
    wait_for(text="Lermine", exact=True, timeout=60)
    assert find(text="Choisis un code parent") is None, "Le code parent a été perdu"
    shot("maj-ok")
    no_crash()
    print("Mise à jour automatique réussie.")


if __name__ == "__main__":
    try:
        if sys.argv[1] == "update":
            update_test(sys.argv[2], sys.argv[3])
        else:
            main(sys.argv[1])
    finally:
        try:
            no_crash()
        except AssertionError as e:
            print(e)
