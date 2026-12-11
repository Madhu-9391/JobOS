package com.jobos.common.ai;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
class ResumeSkillCoverageTest {
    private final ObjectMapper mapper=new ObjectMapper();
    @Test void preservesAllCategorizedSkills() throws Exception {
        String resume="""
            Technical Skills
            Programming: Java, Python, JavaScript, SQL
            Frameworks: Spring Boot, FastAPI, Node.js, Express.js, React.js, Spring Security, JPA/Hibernate
            Architecture & Integration: Microservices Fundamentals, RESTful APIs, Layered Architecture, Service Integration, Web-
            Socket
            Databases: MySQL, MongoDB (NoSQL), SQL Query Optimization
            DevOps & Cloud: Docker, Docker Compose, Cloud Deployment
            Testing: JUnit 5, Mockito, Unit Testing, Integration Testing, API Testing, k6
            AI/ML: scikit-learn, NumPy, Pandas, Machine Learning Fundamentals
            Software Engineering: OOP, DSA, DBMS, SDLC, Software Design, Debugging, Code Refactoring, Technical Documentation
            Tools: Git, GitHub, Maven, Postman
            Professional Experience
            No experience with Kubernetes, Kafka
            """;
        var skills=ResumeSkillCoverage.explicitSkills(resume);
        assertEquals(45,skills.size());
        assertTrue(skills.containsAll(List.of("React","JPA","Hibernate","FastAPI","Spring Security","WebSocket","OOP","API Testing","MongoDB")));
        assertFalse(skills.contains("Kubernetes"));
        assertFalse(skills.contains("Kafka"));
        var old=mapper.readTree("{\"skills\":[\"Java\",\"React.js\",\"REST APIs\",\"JWT\"],\"keywords\":[\"Java\"],\"yearsExperience\":0}");
        var merged=ResumeSkillCoverage.merge(mapper,old,resume);
        assertEquals(46,merged.path("skills").size());
        assertEquals(45,merged.path("explicitSkillCount").asInt());
        assertEquals(0,merged.path("yearsExperience").asInt());
        assertEquals(merged,ResumeSkillCoverage.merge(mapper,merged,resume));
    }
    @Test void excludesNegativeStatements() {
        assertEquals(List.of("Java"),ResumeSkillCoverage.explicitSkills("Skills: Java, No experience with Docker, learning Kubernetes\nEducation\nPython, Kafka"));
    }
    @Test void extractsExplicitBulletedSkillsFromCommonHeadings() {
        String resume = """
            CORE SKILLS
            - Java
            • Python
            ▪ PostgreSQL
            Professional Experience
            - This prose must not be interpreted as a skill
            """;
        assertEquals(List.of("Java", "Python", "PostgreSQL"), ResumeSkillCoverage.explicitSkills(resume));
    }
    @Test void preservesLearningTechnologiesButNotLearningIntent() {
        assertEquals(List.of("Machine Learning Fundamentals","Deep Learning","Reinforcement Learning"),
            ResumeSkillCoverage.explicitSkills("Skills: Machine Learning Fundamentals, Deep Learning, Reinforcement Learning, learning Kubernetes, currently learning Machine Learning, No experience with Deep Learning"));
    }
    @Test void aliasesDoNotConflateTechnologies() {
        assertEquals(ResumeSkillCoverage.key("React.js"),ResumeSkillCoverage.key("React"));
        assertEquals(ResumeSkillCoverage.key("RESTful APIs"),ResumeSkillCoverage.key("REST API"));
        assertNotEquals(ResumeSkillCoverage.key("Java"),ResumeSkillCoverage.key("JavaScript"));
        assertNotEquals(ResumeSkillCoverage.key("Spring"),ResumeSkillCoverage.key("Spring Boot"));
        assertEquals(List.of("JPA","Hibernate"),ResumeSkillCoverage.splitCompound("JPA/Hibernate"));
    }
    @Test void preservesDotNetVariants() {
        assertEquals(List.of("C#", ".NET", ".NET Framework", ".NET 8", "ASP.NET Core"),
            ResumeSkillCoverage.explicitSkills("Skills: C#, .NET, .NET Framework, .NET 8, ASP.NET Core"));
    }
    @Test void recognizesKnownBareSkillsWithoutConsumingNewSections() {
        assertEquals(List.of("Rust","Go","Redis"), ResumeSkillCoverage.explicitSkills("Core skills\nRust\nGo\nRedis\nEducation\nMBA"));
        assertEquals(List.of("Java"), ResumeSkillCoverage.explicitSkills("Skills: Java\nProjects\nPython\nKafka"));
        assertEquals(List.of("Spring Boot","Amazon Web Services","REST API"), ResumeSkillCoverage.explicitSkills("Technical Skills\nSpring Boot\nAmazon Web Services\nREST APIs\nWork History"));
    }
    @Test void excludesSpokenLanguagesButPreservesProgrammingLanguages() {
        assertEquals(List.of("Python","JavaScript"), ResumeSkillCoverage.explicitSkills("Skills: Python\nLanguages: English (fluent), French (basic), JavaScript\nEducation: Masters"));
        assertEquals(List.of("Java","Kotlin","SQLite"), ResumeSkillCoverage.explicitSkills("Technical Skills\nLanguages: Java, Kotlin, English, Hindi\nDatabases: SQLite"));
    }
}
