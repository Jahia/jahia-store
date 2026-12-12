The Server Availability Manager extends the GraphQL API of Jahia with server monitoring, server
availability and maintenance operations for complex containerized environments.

![The probes feed one health check, served by GraphQL and by a servlet](overview.svg)

It provides:

- the status of the health check probes, served by GraphQL and by `/modules/healthcheck`;
- the critical background tasks that are running;
- the server load, as sessions and requests;
- a server shutdown command.

It replaces the Healthcheck module. A project that uses Healthcheck migrates to this module.

The [monitoring page of the Jahia Academy](https://academy.jahia.com/documentation/jahia-cms/jahia-8.2/system-administrator/monitoring-your-jahia-servers)
documents the probes and their configuration.
