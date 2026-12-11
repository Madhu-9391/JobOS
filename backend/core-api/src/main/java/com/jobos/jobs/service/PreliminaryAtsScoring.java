package com.jobos.jobs.service;

import com.jobos.common.ai.ResumeSkillCoverage;
import com.jobos.jobs.dto.AtsScoreResult;
import com.jobos.jobs.entity.Job;
import com.jobos.resume.entity.Resume;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Deterministic evidence-only estimate. It is NOT a contextual/semantic assessment and cannot
 * authorize automatic applications. An unknown skill is not a negative qualification claim. */
final class PreliminaryAtsScoring {
    static final String PREFIX = "PRELIMINARY: ";
    private static final List<String> KNOWN = List.of(
        "Java","JavaScript","TypeScript","Python","C++","C#","Go","Rust","Ruby","PHP","Kotlin","Swift",
        "Spring Boot","Spring Security","Spring MVC","Spring Framework","React","React.js","Angular","Vue.js",
        "Node.js","NodeJS","Express.js","FastAPI","Django","Flask","Hibernate","JPA","JDBC","SQL","MySQL","PostgreSQL",
        "MongoDB","Redis","Oracle","SQL Server","NoSQL","REST API","REST APIs","RESTful APIs","GraphQL","WebSocket",
        "Docker","Kubernetes","AWS","Azure","GCP","Linux","Git","GitHub","Jenkins","CI/CD","Terraform","Kafka",
        "RabbitMQ","Microservices","Microservices Fundamentals","JUnit","JUnit 5","Mockito","Selenium","Playwright",
        "Unit Testing","Integration Testing","API Testing","Manual Testing","k6","Postman","Maven","Gradle",
        "Machine Learning","Deep Learning","scikit-learn","NumPy","Pandas","TensorFlow","PyTorch","OpenCV","YOLO",
        "HTML","CSS","Tailwind CSS","OOP","DSA","DBMS","SDLC","JWT","RBAC","Agile","Scrum","RESTful API","C Programming",
        "Power BI","Tableau","Excel","Data Analysis","Data Engineering","ETL","Spark","Hadoop","Airflow","Snowflake",
        "Embedded Systems","MATLAB","Cypress","TestNG","Spring Cloud","Design Patterns","System Design");
    private PreliminaryAtsScoring() {}
    static AtsScoreResult score(Resume resume, Job job, List<String> skills) {
        Map<String,String> vocabulary=new LinkedHashMap<>();
        for(String s:KNOWN) vocabulary.putIfAbsent(ResumeSkillCoverage.key(s),s);
        Set<String> candidate=new HashSet<>();
        for(String skill:skills) for(String s:ResumeSkillCoverage.splitCompound(skill)) {
            if(s.isBlank()||s.length()<2||s.length()>100) continue;
            String key=ResumeSkillCoverage.key(s); candidate.add(key);
            vocabulary.putIfAbsent(key,s);
        }
        String description=Objects.toString(job.getDescription(),"");
        // Prefer explicit JD declarations; unstructured text is only a lexical signal.
        Map<String,String> mentioned=new LinkedHashMap<>();
        for(String skill:KNOWN) if(contains(description,skill)) mentioned.putIfAbsent(ResumeSkillCoverage.key(skill),skill);
        for(var e:vocabulary.entrySet()) if(contains(description,e.getValue())) mentioned.putIfAbsent(e.getKey(),e.getValue());
        // Avoid double counting generic labels contained inside more specific technologies.
        if(mentioned.containsKey("spring boot")||mentioned.containsKey("spring security")) mentioned.remove("spring framework");
        List<String> matched=new ArrayList<>(), missing=new ArrayList<>();
        for(var e:mentioned.entrySet()) (candidate.contains(e.getKey())?matched:missing).add(e.getValue());
        double ratio=mentioned.isEmpty()?0:(double)matched.size()/mentioned.size();
        // Conservative: absent contextual assessment and unknown experience/education contribute zero.
        // Scores below 75 must never satisfy the default 85 threshold; repository also blocks all preliminary scores.
        int lexical=(int)Math.round(60*ratio);
        int total=Math.min(60,lexical);
        String reason=PREFIX+(mentioned.isEmpty()?"No recognized technical terms in the job description; contextual assessment pending."
            :matched.size()+" of "+mentioned.size()+" recognized technical terms are present in the resume; requirements, seniority and context not yet verified.");
        return new AtsScoreResult(total,lexical,0,0,Math.round(ratio*1000)/10.0,matched,missing,total>=60?"YELLOW":"RED",0,reason);
    }
    private static boolean contains(String text,String value) {
        // Do not match Java inside JavaScript, SQL inside MySQL, etc.
        return Pattern.compile("(?i)(?<![\\p{L}\\p{N}_+#])"+Pattern.quote(value)+"(?![\\p{L}\\p{N}_+#])").matcher(text).find();
    }
}
