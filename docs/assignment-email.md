# Assignment email

The local Docker demo includes a dedicated Mailpit inbox on [localhost:8026](http://localhost:8026). Use [the demo](http://localhost:8088) to log in as Bob once, add him to a project as Alice, and assign a ticket to him. The inbox shows an email addressed to bob@example.test once Kafka and the mail worker have processed the assignment. The notification in FlowTrack follows its existing path. The monitoring inbox remains on port 8025.

When the feature is enabled, a new assignment notification and its email job are saved in one PostgreSQL transaction. Replaying the Kafka event does not create another job. Self-assignments and removals of an assignee do not enqueue emails. Before sending, the worker checks that the user is active, is still a working member of the project, and is the current assignee. An SMTP error schedules a retry after one minute. Mailpit captures messages locally without relaying them.

SMTP acknowledgment and the PostgreSQL commit are separate operations. If the process stops after SMTP accepts an email but before PostgreSQL records the delivery, a retry can send it again. In a shared environment, configure a trusted SMTP relay and credentials, and plan retention and alerting for the mail queue.

Email is enabled by the demo overlay. An API run outside the demo leaves it off by default. To enable it explicitly, set FLOWTRACK_ASSIGNMENT_MAIL_ENABLED=true, SPRING_MAIL_HOST, SPRING_MAIL_PORT and a FLOWTRACK_ASSIGNMENT_MAIL_FROM value accepted by your relay. FLOWTRACK_FRONTENDORIGIN supplies the link in the message.
