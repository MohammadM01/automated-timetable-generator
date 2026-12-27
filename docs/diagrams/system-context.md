# Diagram: System Context

**Document Status:** `PROPOSED`

## 1. Purpose
Shows **iSM Timetables** as a single system boundary alongside its primary user (School Principal), planned future actors, and deferred external integrations.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    Principal["School Principal (Primary User, V1.0)"]
    FutureUsers["Future Users (Coordinators, Teachers, Students, Parents, Platform Admin)"]

    subgraph Boundary["iSM Timetables Platform"]
        System["iSM Timetables Web SaaS (React SPA + Spring Boot Monolith + PostgreSQL)"]
    end

    Email["Future: Email Delivery Service"]
    Billing["Future: Razorpay Subscription Billing"]
    Storage["Future: Object Storage (Logos / Archives)"]
    AI["Future: AI Rule Assistance API"]

    Principal -->|"HTTPS (Configure, Generate, Publish, Export)"| System
    FutureUsers -.->|"Post-V1.0 Role-Based Access"| System
    System -.->|"Deferred (V2.0)"| Email
    System -.->|"Deferred (V2.0)"| Billing
    System -.->|"Deferred"| Storage
    System -.->|"Deferred (V2.1)"| AI
```

## 3. Step-by-Step Walkthrough
1. The **School Principal** interacts exclusively over HTTPS through a web browser.
2. In V1.0, **iSM Timetables** is completely self-contained (zero mandatory external SaaS calls, ₹0 budget).
3. Dashed arrows show planned future roles and integrations isolated behind clean module boundaries so they can be added without re-architecting core scheduling.

## 4. Component Responsibilities
- **School Principal:** Configures school rules, triggers generation, reviews candidates, publishes timetables, downloads Excel/PDF/print outputs.
- **iSM Timetables Platform:** Enforces authentication, tenant isolation, validation, CP-SAT scheduling, independent checking, versioning, and exports.

## 5. Key Design Decisions
- Keep V1.0 free of mandatory external SaaS dependencies (no paid email, AI, or object storage required to run locally).
- Model principal as the sole initial management actor while keeping membership/role tables extensible.

## 6. Failure Scenarios
- External services (once added in V2.0+) being unavailable must never prevent reading already-published timetables or generating local Excel exports.

## 7. Short Interview Explanation
*"In a single glance, iSM Timetables serves the school principal over HTTPS inside a self-contained platform with zero mandatory third-party cloud dependencies in V1.0. Future integrations like Razorpay, email, and AI assistance sit strictly outside the core scheduling boundary."*
