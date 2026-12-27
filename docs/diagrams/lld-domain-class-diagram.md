# LLD Diagram: Core Domain Class Diagram

**Document Status:** `PROPOSED` (Phase 4)

## 1. Purpose
Visualizes core domain aggregates, entities, and value objects across `identity` and `schoolconfig` (distinguishing composition vs association vs optional links).

## 2. Mermaid Diagram

```mermaid
classDiagram
    class User {
        +UUID id
        +String email
        +boolean active
    }
    class School {
        +SchoolId id
        +String timezone
        +SchedulingConfigRevision configRevision
        +bumpConfigRevision()
    }
    class SchoolMembership {
        +UUID id
        +MemberRole role
        +TeacherId optionalTeacherId
        +boolean active
    }
    class Teacher {
        +TeacherId id
        +String displayName
        +EmploymentType employmentType
        +UUID optionalUserId
        +boolean principalProfile
    }
    class TeacherWorkloadPolicy {
        +AcademicYearId yearId
        +boolean teachingEnabled
        +WorkloadLimit limit
    }
    class AcademicYear {
        +AcademicYearId id
        +DateRange range
        +boolean active
    }
    class Standard {
        +UUID id
        +String code
    }
    class ClassSection {
        +ClassSectionId id
        +String divisionLabel
        +String displayName
    }
    class Subject {
        +SubjectId id
        +String code
    }
    class SubjectRequirement {
        +UUID id
        +RequirementScope scopeType
        +WeeklyPeriodCount weeklyPeriods
        +validateBlockSum()
    }
    class LessonBlockSpecification {
        +LessonDuration duration
        +int count
    }
    class TeachingAssignment {
        +UUID id
        +WeeklyPeriodCount allocatedPeriods
    }

    User "1" --> "0..*" SchoolMembership : holds
    School "1" --> "0..*" SchoolMembership : grants
    School "1" *-- "0..*" AcademicYear : owns
    SchoolMembership "0..1" --> "0..1" Teacher : optionalLink
    User "0..1" --> "0..*" Teacher : optionalLogin
    Teacher "1" *-- "0..*" TeacherWorkloadPolicy : yearPolicies
    AcademicYear "1" *-- "0..*" Standard : defines
    Standard "1" *-- "0..*" ClassSection : groups
    Subject "1" --> "0..*" SubjectRequirement : specifiedBy
    SubjectRequirement "1" *-- "1..*" LessonBlockSpecification : decomposesInto
    ClassSection "1" --> "0..*" TeachingAssignment : receives
    Subject "1" --> "0..*" TeachingAssignment : covers
    Teacher "1" --> "0..*" TeachingAssignment : delivers
```

## 3. Walkthrough
- `Principal` is a `User` holding `SchoolMembership(role=PRINCIPAL)` optionally linked to a `Teacher(principalProfile=true)` (`BR-003`).
- `SubjectRequirement` owns `LessonBlockSpecification` via composition (`*--`) enforcing `Σ(duration × count) == weeklyPeriods` (`BR-005`).

## 4. Design Decisions
- Immutable Java 21 `record`s for value objects (`SchoolId`, `WorkloadLimit`, `LessonDuration`, `SchedulingConfigRevision`).
- Mutable domain classes (not `record`s!) only where lifecycle/identity mutates.

## 5. Failure Scenarios
- Mixing `Teacher.displayName` as identity would merge two `A. Sharma` staff — prevented by immutable `TeacherId`.

## 6. Interview Explanation
*"Separating `User`, `SchoolMembership`, and `Teacher` lets principals teach zero periods while keeping teachers login-free. Composing `LessonBlockSpecification` under `SubjectRequirement` ensures odd leftover periods are never silently dropped."*
