# Lermine

Appli Android familiale pour écouter des podcasts choisis par les parents, même en mode avion.
Usage privé. Aucune publicité, aucun compte, aucune donnée collectée.

## Installer ou mettre à jour

1. Sur le téléphone, ouvrir https://github.com/mazelx/Lermine/releases/latest/download/Lermine.apk (le téléchargement démarre), ou la page https://github.com/mazelx/Lermine/releases/latest
2. Sur la page, toucher le fichier `Lermine-1.0.X.apk` pour le télécharger.
3. Ouvrir le fichier téléchargé, puis autoriser l'installation depuis le navigateur si Android le demande.
4. Toucher **Installer** (ou **Mettre à jour**). Les histoires déjà téléchargées sont conservées.

L'APK est universel : le même fichier marche sur un Android récent et sur un Android 8.

## Mises à jour

À partir de la version 1.0.9, l'appli vérifie elle-même les nouvelles versions quand on ouvre le mode parent.
1. Mode parent → encart « Mises à jour » → **Mettre à jour** (en Wi-Fi).
2. La première fois seulement : **Autoriser**, activer l'interrupteur pour Lermine, revenir, puis **Mettre à jour**.
3. Si Android le demande, toucher **Mettre à jour** / **Installer**. Sur Android 12 et plus, cette confirmation disparaît souvent à partir de la deuxième fois.

Si le téléphone est épinglé sur Lermine, le désépingler avant de mettre à jour.

## Utilisation

- **Premier lancement** : choisir un code parent à 4 chiffres (à taper deux fois).
- **Mode enfant** (par défaut) : liste des histoires validées et téléchargées, une par ligne (image à gauche, titre à droite). Une barre de recherche par mots clés et des filtres par podcast (plusieurs à la fois) aident à retrouver une histoire.
- **Mode lecture** : dès qu'une histoire joue, la liste disparaît. Écran sombre et sobre avec seulement lecture/pause et reculer/avancer de 15 secondes. « Retour aux histoires » n'apparaît qu'une fois la lecture en pause. La lecture reprend là où elle s'était arrêtée.
- **Mode parent** : petit cadenas en haut à droite, puis le code.
  - Ouvrir un flux, chercher un épisode, toucher **Valider** : il se télécharge dès qu'il y a du Wi-Fi.
  - **Retirer** supprime le fichier du téléphone.
  - Ajouter ou supprimer un flux RSS, voir l'espace utilisé, régler la minuterie (15, 30, 45 min ou fin de l'épisode, avec baisse progressive du son).
  - **Podcasts suggérés** : une liste de podcasts pour enfants vérifiés, à ajouter d'un toucher.
  - **Partager Lermine** : envoie le lien d'installation et les étapes à un proche (SMS, WhatsApp, e-mail…).
  - Le mode parent se referme tout seul après 2 minutes hors de l'appli.
- Code oublié : désinstaller puis réinstaller l'appli (les téléchargements sont perdus).

## Pour les développeurs

Kotlin, Jetpack Compose, Media3, WorkManager. `minSdk` 26 (Android 8).
Chaque envoi sur la branche `lermine` lance [le workflow](.github/workflows/build.yml) : tests unitaires (dont la lecture des vrais flux), APK signé, parcours complet sur un émulateur Android 8, puis publication dans Releases.
La clé de signature est dans les secrets du dépôt (`LERMINE_KEYSTORE_B64`, `LERMINE_KEYSTORE_PASSWORD`) : elle ne doit jamais changer, sinon les mises à jour ne s'installent plus.
