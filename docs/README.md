# Documentation index

| Document | Contents |
| --- | --- |
| [architecture.md](architecture.md) | System context, Docker Compose deployment, backend components, frontend structure, sequence diagrams (login, registration, publish, response, upload), background jobs, security layers, design evolution |
| [domain-model.md](domain-model.md) | Entity-relationship diagram from the Flyway migrations and state machines for RFI, vendor, response, addendum and clarification |
| [roles-and-permissions.md](roles-and-permissions.md) | The four roles, permission matrix, ownership and qualification rules, vendor visibility |
| [api-reference.md](api-reference.md) | Every REST endpoint with roles, bodies, status codes and notes |
| [events-jobs-and-emails.md](events-jobs-and-emails.md) | Domain events, who is emailed, scheduled jobs and locks, failure isolation |
| [configuration.md](configuration.md) | Backend properties, environment variables, frontend build variables, Keycloak realm settings |
| [development.md](development.md) | Repo layout, running and testing, conventions, adding endpoints and migrations, troubleshooting |
| [../README.md](../README.md) | Product intro, step-by-step install playbook, third-party licensing, deployment, virus scanning and security operations |
| [superpowers/](superpowers/specs/2026-11-25-rfi-portal-design.md) | Original design, plan, brainstorming and build report (history; the code and these documents win where they differ) |
| [superpowers/reports/](superpowers/reports/) | Build time report (per task) and AI cost report (tokens and dollars by role and task) |
| [ui-theming.md](ui-theming.md) | Colors and theming: token roles, light/dark, where the warm orange accent is used, contrast guarantees |
| [ui-preview/](ui-preview/) | Screenshots of the application and the Keycloak theme |

Diagrams: Mermaid sources in [diagrams/src/](diagrams/src/), PNG renders in [diagrams/](diagrams/). The diagrams are also
embedded as Mermaid blocks in the documents above, which GitHub renders directly. Run `docs/verify-docs.sh` to check links,
images, diagram syntax and secret-looking strings.
