# Événements Kafka de FlowTrack

Depuis infrastructure, lancer `docker compose up -d kafka`. Le broker de développement est publié sur localhost:19092. L’API accepte la variable KAFKA_BOOTSTRAP_SERVERS.

Les événements de ticket utilisent le topic flowtrack.issue.events : ISSUE_CREATED, ISSUE_UPDATED, ISSUE_ASSIGNED, ISSUE_STATUS_CHANGED et ISSUE_DELETED. Une désassignation a un newAssigneeId nul. Les commentaires produisent COMMENT_CREATED et, pour chaque membre mentionné, COMMENT_MENTIONED sur flowtrack.comment.events. Chaque message contient eventId, schemaVersion, occurredAt, aggregateType, aggregateId, projectId, actorId et data. La clé Kafka est le projectId.

Un événement ISSUE_STATUS_CHANGED contient les statuts avant et après la transition, ainsi que les identifiants du créateur et du responsable au moment du changement. En revue ou Terminé, le consommateur ajoute une notification dans la boîte de chacun de ces destinataires, sauf la personne qui a effectué le déplacement. Si le créateur est aussi responsable, il reçoit au plus une notification. La contrainte unique sur événement et destinataire protège la relecture Kafka. Les anciens événements de statut, sans destinataires, sont ignorés par ce consommateur. L’historique continue à enregistrer toutes les transitions.

La boîte de notifications relit sa première page toutes les dix secondes quand l’onglet est visible, même si le panneau est fermé. Elle se remet à jour au retour sur l’onglet. La consultation des anciennes pages suspend ce rafraîchissement pour conserver la liste affichée. Le bouton Actualiser revient à la première page.

La modification métier et la ligne outbox sont enregistrées dans une transaction PostgreSQL. Le publisher envoie les lignes disponibles et les marque publiées après acquittement. Le délai après erreur augmente jusqu’à 60 secondes. Les lignes publiées sont nettoyées après sept jours. Un arrêt entre acquittement et commit peut republier le même eventId : les futurs consommateurs doivent le dédupliquer. L’ordre Kafka est propre à une partition d’un topic.

OutboxIntegrationTest vérifie le rollback, suspend le broker de test durant une assignation, le relance et lit les messages dans Kafka. Le test navigateur utilise un broker Kafka temporaire sur le port 29092 et vérifie les activités visibles par Bob.
