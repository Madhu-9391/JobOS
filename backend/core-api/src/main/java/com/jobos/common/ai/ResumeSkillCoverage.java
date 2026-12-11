package com.jobos.common.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.*;
import java.util.regex.Pattern;

/** Preserve explicitly listed resume skills independently of the language model.
 * Only parse declared skill sections/categories; never infer proficiency from arbitrary prose. */
public final class ResumeSkillCoverage {
    private static final Pattern CATEGORY = Pattern.compile("^\\s*([\\p{L}][\\p{L}\\p{N} /&+_.-]{0,55})\\s*:\\s*(.*)$");
    private static final Pattern ITEM = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .+#/()&_-]{0,99}$");
    private static final Pattern BULLET = Pattern.compile("^\\s*[•●▪◦*\\-]\\s+.+$");
    private static final Pattern NEGATED = Pattern.compile("(?i)\\b(no|not|without|learning|wanted|required|experience|familiarity)\\b");
    private static final Set<String> HEADINGS = Set.of("skills","key skills","core skills","technical skills","technical skills and tools","technical skills & tools","technical expertise","areas of expertise","skills and tools","skills & tools","tools and technologies","tools & technologies","technologies","tech stack","core competencies","technical competencies","skills and technologies","skills & technologies");
    private static final Set<String> CATEGORIES = Set.of("programming","programming languages","languages","frameworks","frameworks & libraries","frameworks and libraries","libraries","frontend","front end","backend","back end","architecture & integration","architecture and integration","architecture","integration","databases","database","devops & cloud","devops and cloud","devops","cloud","testing","ai/ml","ai & ml","machine learning","software engineering","tools","developer tools","web technologies","other skills","technical tools","methodologies","version control","operating systems","data structures & algorithms");
    private static final Map<String,String> ALIASES = Map.ofEntries(
        Map.entry("react.js","React"),Map.entry("reactjs","React"),Map.entry("react","React"),
        Map.entry("nodejs","Node.js"),Map.entry("node.js","Node.js"),Map.entry("expressjs","Express.js"),Map.entry("express.js","Express.js"),
        Map.entry("js","JavaScript"),Map.entry("ts","TypeScript"),Map.entry("postgres","PostgreSQL"),Map.entry("postgresql","PostgreSQL"),
        Map.entry("springboot","Spring Boot"),Map.entry("restful apis","REST API"),Map.entry("restful api","REST API"),Map.entry("rest apis","REST API"),Map.entry("rest api","REST API"),
        Map.entry("web-socket","WebSocket"),Map.entry("web socket","WebSocket"),Map.entry("websocket","WebSocket"),Map.entry("websockets","WebSocket"),
        Map.entry("mongodb (nosql)","MongoDB"),Map.entry("oop","OOP"),Map.entry("object-oriented programming","OOP"),Map.entry("object oriented programming","OOP"),
        Map.entry("dsa","DSA"),Map.entry("data structures and algorithms","DSA"),Map.entry("data structures & algorithms","DSA"),
        Map.entry("dbms","DBMS"),Map.entry("database management systems","DBMS"),
        Map.entry("sdlc","SDLC"),Map.entry("software development life cycle","SDLC"),Map.entry("software development lifecycle","SDLC"),
        Map.entry("rbac","RBAC"),Map.entry("role-based access control","RBAC"),Map.entry("jwt","JWT"),Map.entry("json web token","JWT"),
        Map.entry("jpa/hibernate","JPA/Hibernate"),Map.entry("junit5","JUnit 5"),Map.entry("junit 5","JUnit 5"));
    // A bare line is ambiguous: only known technology names may extend a skill section.
    private static final Set<String> BARE_TECH = Set.of(
        "java","python","sql","rust","go","redis","kotlin","scala","swift","ruby","php","perl",
        "javascript","typescript","c","c++","c#","f#",".net",".net framework",".net 8",
        "spring boot","spring security","react","angular","vue","node.js","express.js",
        "postgresql","mysql","mongodb","sqlite","docker","kubernetes","terraform","git","github",
        "linux","aws","azure","gcp","amazon web services","rest api","websocket","html","css",
        "jpa","hibernate","jwt","oauth","kafka","rabbitmq","machine learning","deep learning",
        "pandas","numpy","fastapi","django","flask","junit","mockito","maven","gradle");
    private static final Set<String> SPOKEN_LANGUAGES = Set.of(
        "english","telugu","tamil","hindi","french","spanish","german","italian","portuguese",
        "arabic","mandarin","chinese","japanese","korean","russian","bengali","urdu","malayalam",
        "kannada","marathi","gujarati","punjabi","dutch","polish","vietnamese","thai","nepali");
    private static boolean spokenLanguage(String value) {
        return SPOKEN_LANGUAGES.contains(clean(value).toLowerCase(Locale.ROOT).replaceFirst("\\s*\\([^)]*\\)$","").strip());
    }
    private static boolean bareTechnology(String value) {
        return BARE_TECH.contains(key(value));
    }
    private ResumeSkillCoverage() {}
    private static String clean(String value) {return value.strip().replaceAll("\\s+"," ");}
    public static String key(String value) {
        String clean=clean(value).toLowerCase(Locale.ROOT);
        return ALIASES.getOrDefault(clean,clean).toLowerCase(Locale.ROOT);
    }
    private static String display(String value) {
        String v=clean(value);
        return ALIASES.getOrDefault(v.toLowerCase(Locale.ROOT),v);
    }
    public static List<String> splitCompound(String value) {
        String v=clean(value);
        if(v.matches("(?i)JPA\\s*/\\s*Hibernate")) return List.of("JPA","Hibernate");
        return List.of(display(v));
    }
    private static void add(Map<String,String> out,String value) {
        for(String skill:splitCompound(value)) if(!skill.isBlank()) out.putIfAbsent(key(skill),skill);
    }
    private static boolean validItem(String value) {
        return (ITEM.matcher(value).matches() || value.matches("(?i)[.]NET(?: [A-Za-z0-9.]+){0,3}")) && value.split("\\s+").length<=6 && !NEGATED.matcher(value.replaceAll("(?i)\\b(?:machine|deep|reinforcement|supervised|unsupervised|transfer|federated)\\s+learning\\b", "ML")).find()
                && !value.equalsIgnoreCase("none") && !value.equalsIgnoreCase("unknown");
    }
    private static void parseList(Map<String,String> out,String list) {
        for(String value:list.split("[,;|]")) {
            String v=clean(value.replaceFirst("^[•●▪◦*\\-]\\s*",""));
            if(validItem(v) && !spokenLanguage(v)) add(out,v);
        }
    }
    private static boolean listLine(String text) {
        if(!text.contains(",") && !text.contains(";") && !text.contains("|")) return false;
        for(String item:text.split("[,;|]")) if(!item.isBlank() && !validItem(clean(item))) return false;
        return true;
    }
    public static List<String> explicitSkills(String raw) {
        if(raw==null || raw.length()>50_000 || raw.stripLeading().startsWith("{")) return List.of();
        // PDF line-break artifacts: e.g. Web-\\nSocket. Preserve legitimate hyphenated names via aliases.
        String text=raw.replaceAll("(?i)web-\\s*\\R\\s*socket","WebSocket");
        String[] lines=text.split("\\R");
        Map<String,String> out=new LinkedHashMap<>();
        boolean inSection=false;
        for(int i=0;i<lines.length;i++){
            String line=lines[i].strip();
            if(line.isBlank()) continue;
            String label=line.toLowerCase(Locale.ROOT).replaceFirst(":$","").strip();
            if(HEADINGS.contains(label)){inSection=true;continue;}
            var m=CATEGORY.matcher(line);
            if(m.matches()){
                String category=m.group(1).strip().toLowerCase(Locale.ROOT);
                boolean heading=HEADINGS.contains(category);
                if(heading) inSection=true;
                if(heading || (inSection && CATEGORIES.contains(category))){
                    String value=m.group(2).strip();
                    while(i+1<lines.length){
                        String next=lines[i+1].strip();
                        if(next.isBlank() || CATEGORY.matcher(next).matches() || HEADINGS.contains(next.toLowerCase(Locale.ROOT))) break;
                        if(value.isBlank() && (listLine(next)||validItem(next)) || (value.endsWith(",")||value.endsWith(";")||value.endsWith("|")) && listLine(next)){
                            value+=" "+next;i++;
                        }else break;
                    }
                    parseList(out,value);continue;
                }
                inSection=false;continue;
            }
            if(inSection && (listLine(line) || BULLET.matcher(line).matches() || bareTechnology(line))){parseList(out,line);continue;}
            // A new unlabeled heading or prose ends the explicitly declared skill section.
            inSection=false;
        }
        return List.copyOf(out.values());
    }
    public static JsonNode merge(ObjectMapper mapper,JsonNode extracted,String raw) {
        List<String> explicit=explicitSkills(raw);
        if(explicit.isEmpty() || !(extracted instanceof ObjectNode)) return extracted;
        ObjectNode result=extracted.deepCopy();
        Map<String,String> skills=new LinkedHashMap<>();
        explicit.forEach(v->add(skills,v));
        for(JsonNode skill:extracted.path("skills")) if(skill.isTextual()) add(skills,skill.asText());
        Map<String,String> keywords=new LinkedHashMap<>(skills);
        for(JsonNode keyword:extracted.path("keywords")) if(keyword.isTextual()) add(keywords,keyword.asText());
        result.set("skills",mapper.valueToTree(skills.values()));
        result.set("keywords",mapper.valueToTree(keywords.values()));
        result.put("explicitSkillCount",explicit.size());
        return result;
    }
}
