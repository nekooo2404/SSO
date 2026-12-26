# Enterprise SSO & QSystem

Shared identity, entitlement, and workspace governance platform connecting a multi-tenant Enterprise SSO control plane with dedicated per-enterprise QSystem and companion software silos.

## Language

### Organization & Isolation

**Enterprise**:
A customer organization subscribed to one or more software products on the platform.
_Avoid_: Customer, account, client

**Silo**:
A physically isolated software deployment dedicated to a single Enterprise, with its own database, storage, search index, and private network.
_Avoid_: Instance, stack, pod

**Tenant Realm**:
The isolated authentication namespace within SSO belonging to one Enterprise.
_Avoid_: Directory, domain, pool

### Roles & Ownership

**Global Admin**:
A platform operator who onboards Enterprises, provisions each Company Owner, and sets the Entitlement Ceiling.
_Avoid_: Superuser, root, system admin

**Company Owner**:
The primary account granted by Global Admin to govern an Enterprise's Core HRM directory, employee access grants, and App Admin delegation.
_Avoid_: Tenant admin, boss, master user

**App Admin**:
An employee designated by the Company Owner to administer operations inside a single entitled software product.
_Avoid_: Module manager, sub-admin

### Entitlements & Governance

**Entitlement Ceiling**:
The maximum set of software products, modules, features, seat quota, and subscription term authorized by Global Admin for an Enterprise; no Company Owner or App Admin may grant beyond it.
_Avoid_: License, plan, permission limit

**Single-App Owner Mode**:
The automatic governance state when an Enterprise has exactly one active software product, making the Company Owner its direct App Admin without an extra delegation step.
_Avoid_: Simple mode, solo mode

**Multi-App Delegated Mode**:
The automatic governance state when an Enterprise has two or more active software products, preserving prior App Admin continuity while enabling per-software App Admin delegation and handover.
_Avoid_: Enterprise mode, advanced mode

**Core HRM**:
The baseline employee directory and access-grant workspace inside the SSO Enterprise Portal used by a Company Owner to onboard staff and assign software permissions across all subscribed products.
_Avoid_: Mini-HR, local users

**Access Request**:
A guided workflow triggered when an employee attempts to use an ungranted feature (routed to Company Owner/App Admin) or when a Company Owner requests an unsubscribed module (routed to Global Admin).
_Avoid_: 403 ticket, support request

### Authentication & Workspace Experience

**Workspace Hub**:
The unified post-login portal (`sso.qtsgroup.vn`) adapting to the caller's persona: Global Admin console, Company Owner governance, App Admin view, or End-User App Launcher with personal security controls.
_Avoid_: Admin dashboard, landing page

**Email Domain Discovery**:
Routing a signing-in user directly to their Enterprise's Tenant Realm based on their verified corporate email domain without exposing other Enterprises on the platform.
_Avoid_: Tenant dropdown, company picker

**Grace Period**:
The post-expiration window during which an Enterprise sees renewal reminders before its Silos transition to read-only preservation rather than locking out or deleting data.
_Avoid_: Trial window, suspension delay
