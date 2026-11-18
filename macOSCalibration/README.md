# Shelly Color Calibration

Application macOS indépendante de l’application Android, à ouvrir dans Xcode avec
`macOSCalibration.xcodeproj`.

## Utilisation

1. Démarrer l’application et autoriser l’accès à la caméra.
2. Pour une caméra de continuité, choisir l’iPhone dans le sélecteur de caméra.
   Pour capturer l’aperçu d’une app iPhone avec réglages manuels, démarrer la recopie
   de l’écran, ouvrir l’app caméra, cliquer sur `Recopie iPhone…` et sélectionner sa
   fenêtre. Autoriser l’enregistrement de l’écran dans macOS si demandé.
3. Vérifier les états d’exposition et de balance des blancs. Avec une caméra de
   continuité, l’application demande le mode verrouillé lorsque macOS l’expose.
   Avec la recopie d’écran, les réglages proviennent de l’app iPhone. La capture
   inclut l’interface de cette app; placer la zone `MUR` uniquement sur son aperçu
   vidéo.
4. Connecter l’ampoule (adresse par défaut `192.168.1.33`). Les identifiants sont
   facultatifs et restent en mémoire uniquement pendant l’exécution.
5. En mode caméra, placer `MUR` sur une surface mate éclairée indirectement par
   l’ampoule, sans cadrer directement la lampe. En mode recopie, placer la pastille
   sur une zone uniforme du viseur iPhone.
6. Pour comparer à une couleur de référence, cocher l’option et placer `REF` sur un
   patch qui apparaît dans l’image capturée. Cette comparaison est optionnelle.
7. Lancer la mire : six teintes, chacune à 100, 75, 50, 25 puis 0 % de saturation.
   Chaque commande RGB utilise une transition de 0,5 s, puis attend 2 s avant de
   moyenner cinq lectures.
8. Exporter le CSV pour conserver les valeurs demandées et mesurées.

Les pastilles `MUR` et `REF` peuvent être déplacées dans l’aperçu. En mode recopie,
la zone `MUR` doit couvrir une partie uniforme du viseur de l’app iPhone. La lumière
reste sur la dernière couleur commandée à la fin ou à l’arrêt de la mire.

## Limites de mesure

Les valeurs caméra sont des RGB de capteur, pas une mesure CIE/Delta-E ni un
colorimètre étalonné. Elles dépendent de la webcam, du mur, de l’écran de référence,
de la lumière ambiante et de la géométrie. Le CSV fournit donc une comparaison
indicative reproductible, pas une correction colorimétrique absolue. Aucun réglage
Android n’est modifié automatiquement.

La disponibilité du verrouillage exposition/balance des blancs dépend de ce
qu’expose la caméra de continuité à AVFoundation. En mode recopie d’écran, les
mesures portent sur l’aperçu affiché par l’app iPhone, pas sur les pixels bruts du
capteur; l’interface, le redimensionnement et la compression peuvent influencer les
résultats.
