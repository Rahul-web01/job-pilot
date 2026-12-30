package com.jobpilot.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Technology skills job posts ask for, with the other ways posts write them and a free place to learn each one.
 * Used by the ATS check (which of the job's keywords your resume PDF shows) and the skill-gap list.
 */
public final class SkillVocabulary {

    public record Skill(String name, List<String> aliases, String learnUrl) {
    }

    private static Skill s(String name, String learn, String... aliases) {
        List<String> all = new ArrayList<>();
        if (!AMBIGUOUS.contains(name)) all.add(name.toLowerCase(Locale.ROOT)); // "go" is also an English word
        for (String a : aliases) all.add(a);
        return new Skill(name, List.copyOf(all), learn);
    }

    private static final String RM = "https://roadmap.sh/";
    private static final java.util.Set<String> AMBIGUOUS = java.util.Set.of("Go");

    public static final List<Skill> ALL = List.of(
            s("Java", RM + "java"), s("Python", RM + "python"), s("JavaScript", RM + "javascript", "js", "es6"),
            s("TypeScript", RM + "typescript"), s("Kotlin", RM + "kotlin"), s("Go", RM + "golang", "golang", "go lang", "go language"),
            s("Rust", RM + "rust"), s("C++", RM + "cpp", "cpp"), s("C#", RM + "aspnet-core", "c sharp"),
            s(".NET", RM + "aspnet-core", "dotnet", "asp.net"), s("PHP", RM + "php"), s("Ruby", "https://www.ruby-lang.org/en/documentation/"),
            s("Scala", "https://docs.scala-lang.org/"), s("Swift", RM + "swift-ui"), s("Dart", RM + "flutter"),
            s("Spring Boot", RM + "spring-boot", "springboot"), s("Spring", RM + "spring-boot", "spring framework", "spring mvc"),
            s("Hibernate", RM + "spring-boot", "jpa"), s("Microservices", RM + "system-design", "microservice", "micro services"),
            s("REST APIs", RM + "api-design", "rest api", "restful", "rest apis", "rest services"),
            s("GraphQL", RM + "graphql"), s("gRPC", "https://grpc.io/docs/"), s("Kafka", "https://kafka.apache.org/quickstart", "apache kafka"),
            s("RabbitMQ", "https://www.rabbitmq.com/tutorials"), s("Redis", RM + "redis"),
            s("SQL", RM + "sql"), s("MySQL", RM + "sql"), s("PostgreSQL", RM + "postgresql-dba", "postgres"),
            s("MongoDB", RM + "mongodb", "mongo"), s("Oracle", "https://www.oracle.com/database/technologies/appdev/sql.html", "oracle db", "pl/sql", "plsql"),
            s("Elasticsearch", "https://www.elastic.co/guide/index.html", "elastic search"), s("Cassandra", "https://cassandra.apache.org/doc/latest/"),
            s("React", RM + "react", "react.js", "reactjs"), s("Angular", RM + "angular", "angularjs"), s("Vue", RM + "vue", "vue.js", "vuejs"),
            s("Next.js", RM + "nextjs", "nextjs"), s("Node.js", RM + "nodejs", "nodejs", "node js"), s("Express", RM + "nodejs", "express.js", "expressjs"),
            s("Django", RM + "django"), s("Flask", "https://flask.palletsprojects.com/"), s("FastAPI", "https://fastapi.tiangolo.com/tutorial/"),
            s("HTML", RM + "frontend", "html5"), s("CSS", RM + "frontend", "css3"), s("Tailwind", "https://tailwindcss.com/docs", "tailwindcss"),
            s("Redux", RM + "react"), s("React Native", RM + "react-native"), s("Flutter", RM + "flutter"), s("Android", RM + "android"),
            s("iOS", RM + "ios"),
            s("AWS", RM + "aws", "amazon web services", "ec2", "s3", "lambda"), s("Azure", "https://learn.microsoft.com/en-us/training/azure/", "microsoft azure"),
            s("GCP", "https://cloud.google.com/learn/training", "google cloud"), s("Docker", RM + "docker", "containers", "containerization"),
            s("Kubernetes", RM + "kubernetes", "k8s"), s("Terraform", RM + "terraform"), s("Jenkins", RM + "devops"),
            s("CI/CD", RM + "devops", "cicd", "ci cd", "continuous integration"), s("GitHub Actions", RM + "devops"),
            s("Git", RM + "git-github", "github", "gitlab", "bitbucket"), s("Linux", RM + "linux", "unix", "shell scripting", "bash"),
            s("Nginx", "https://nginx.org/en/docs/beginners_guide.html"), s("Maven", "https://maven.apache.org/guides/getting-started/", "gradle"),
            s("JUnit", "https://junit.org/junit5/docs/current/user-guide/", "junit5"), s("Mockito", "https://site.mockito.org/"),
            s("Selenium", RM + "qa"), s("Playwright", "https://playwright.dev/docs/intro"), s("Cypress", "https://docs.cypress.io/"),
            s("Postman", RM + "qa"), s("Unit testing", RM + "qa", "unit tests", "tdd", "test driven"),
            s("Data structures", RM + "datastructures-and-algorithms", "dsa", "algorithms", "data structure"),
            s("OOP", RM + "computer-science", "object oriented", "object-oriented", "oops"), s("System design", RM + "system-design", "design patterns", "low level design", "lld", "hld"),
            s("Machine learning", RM + "machine-learning", "ml", "deep learning"), s("AI / LLMs", RM + "ai-engineer", "llm", "llms", "generative ai", "genai", "rag", "langchain", "openai"),
            s("TensorFlow", "https://www.tensorflow.org/tutorials"), s("PyTorch", "https://pytorch.org/tutorials/"),
            s("Pandas", "https://pandas.pydata.org/docs/getting_started/", "numpy"), s("Spark", RM + "data-engineer", "pyspark", "apache spark"),
            s("Hadoop", RM + "data-engineer"), s("Airflow", RM + "data-engineer", "apache airflow"), s("ETL", RM + "data-engineer", "data pipelines", "data pipeline"),
            s("Power BI", RM + "data-analyst", "powerbi"), s("Tableau", RM + "data-analyst"), s("Excel", RM + "data-analyst", "ms excel", "advanced excel"),
            s("Snowflake", "https://docs.snowflake.com/en/user-guide-getting-started"), s("Databricks", "https://www.databricks.com/learn/training"),
            s("Jira", "https://www.atlassian.com/software/jira/guides"), s("Agile", RM + "devops", "scrum"),
            s("Networking", RM + "computer-science", "tcp/ip", "tcp ip"), s("Cybersecurity", RM + "cyber-security", "security testing", "owasp"),
            s("Blockchain", RM + "blockchain", "web3", "solidity"), s("Salesforce", "https://trailhead.salesforce.com/"), s("SAP", "https://learning.sap.com/"));

    private static final Map<String, Pattern> PATTERNS = new ConcurrentHashMap<>();

    private SkillVocabulary() {
    }

    private static boolean word(String lower, String term) {
        return PATTERNS.computeIfAbsent(term, t -> Pattern.compile("(?<![a-z0-9+#.])" + Pattern.quote(t) + "(?![a-z0-9+#])"))
                .matcher(lower).find();
    }

    /**
     * Whether the text mentions the skill under any of its names. A name inside a longer skill's name doesn't count:
     * "Spring Boot" alone isn't also "Spring", and "React Native" isn't also "React".
     */
    public static boolean mentioned(String text, Skill skill) {
        if (text == null || text.isBlank()) return false;
        String lower = text.toLowerCase(Locale.ROOT);
        for (String a : skill.aliases()) {
            if (!word(lower, a)) continue;
            String masked = lower;
            for (Skill other : ALL) {
                if (other == skill) continue;
                for (String longer : other.aliases()) {
                    if (longer.length() > a.length() && word(longer, a) && !skill.aliases().contains(longer)) {
                        masked = PATTERNS.computeIfAbsent(longer, t -> Pattern.compile("(?<![a-z0-9+#.])" + Pattern.quote(t) + "(?![a-z0-9+#])"))
                                .matcher(masked).replaceAll(" ");
                    }
                }
            }
            if (word(masked, a)) return true;
        }
        return false;
    }

    /** Every skill the text mentions, in list order. */
    public static List<Skill> in(String text) {
        if (text == null || text.isBlank()) return List.of();
        return ALL.stream().filter(sk -> mentioned(text, sk)).toList();
    }
}
