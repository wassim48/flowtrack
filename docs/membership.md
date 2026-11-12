# Membres et révocation des accès

Les administrateurs peuvent ajouter, changer le rôle ou retirer un membre
dans le panneau Membres du tableau. Une personne doit être conservée comme
administrateur du projet. Le changement de son propre rôle nécessite une
confirmation dans l’interface.

L’API PATCH /api/projects/{projectId}/members/{userId} attend role et
expectedRole. DELETE sur la même route attend le paramètre expectedRole.
Une modification concurrente du rôle renvoie HTTP 409.
Le contrôle administrateur et le nombre d’administrateurs sont vérifiés
après verrouillage de la ligne du projet.

Le retrait et le passage en VIEWER désassignent les tickets de cette personne
dans ce projet, incrémentent leurs versions et enregistrent les événements
ISSUE_ASSIGNED. Ils conservent le compte utilisateur, les commentaires,
l’historique et les adhésions aux autres projets.

Les événements MEMBER_ADDED, ROLE_CHANGED et MEMBER_REMOVED sont inscrits
dans l’outbox et publiés sur flowtrack.membership.events. Les vues ouvertes
rechargent les droits à leur réception. Une session retirée ferme son flux
projet puis supprime le tableau et les fiches affichés après le refus API.

MembershipIntegrationTest couvre la lecture seule, le retrait par projet,
la protection du dernier administrateur, les retraits simultanés et une
écriture en attente pendant la révocation. Playwright vérifie la rétrogradation
puis le retrait de Bob tandis que les sessions d’Alice et Carol restent ouvertes.
