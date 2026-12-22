package io.github.tejes49.qrivo.spring.payments;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/** Rules about the repository's files that no unit test of the code would notice breaking. */
class RepositoryRulesTest {

    private static final Set<String> SKIPPED_FOLDERS = Set.of("target", ".git", ".idea", ".vscode", "node_modules");

    /** Something like a real Razorpay key ID. The fake ones in the tests are in Java files, not config. */
    private static final Pattern KEY_ID = Pattern.compile("rzp_(live|test)_[A-Za-z0-9]{8,}");

    /** A secret setting in YAML ({@code key-secret: x}) or a properties file ({@code ...key-secret=x}). */
    private static final Pattern SECRET_SETTING = Pattern.compile(
            "(key-id|key-secret|webhook-secret|keyId|keySecret|webhookSecret)\\s*[:=]\\s*(.*)$");

    private static Path root() {
        Path dir = Path.of("").toAbsolutePath();
        while (dir != null && !Files.exists(dir.resolve("qr-ivo-core"))) {
            dir = dir.getParent();
        }
        assertThat(dir).as("the repository root").isNotNull();
        return dir;
    }

    private static List<Path> configFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> all = Files.walk(root())) {
            all.filter(Files::isRegularFile)
                    .filter(p -> {
                        for (Path part : root().relativize(p)) {
                            if (SKIPPED_FOLDERS.contains(part.toString())) {
                                return false;
                            }
                        }
                        return true;
                    })
                    .filter(p -> p.toString().matches(".*\\.(ya?ml|properties|env)$"))
                    .forEach(files::add);
        }
        return files;
    }

    @Test
    void noCommittedConfigFileHoldsARazorpayKeyOrSecret() throws IOException {
        List<Path> files = configFiles();
        assertThat(files).as("the sample's application.yml at least").isNotEmpty();
        List<String> problems = new ArrayList<>();
        for (Path file : files) {
            List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
            for (int i = 0; i < lines.size(); i++) {
                String line = lines.get(i).strip();
                if (line.startsWith("#")) {
                    continue;
                }
                if (KEY_ID.matcher(line).find()) {
                    problems.add(file + ":" + (i + 1) + " looks like a Razorpay key ID");
                }
                Matcher setting = SECRET_SETTING.matcher(line);
                if (setting.find()) {
                    String value = setting.group(2).replaceAll("\\s+#.*$", "").strip();
                    if (!value.isEmpty() && !value.matches("\"?\\$\\{[A-Za-z0-9_.:-]*}\"?")) {
                        problems.add(file + ":" + (i + 1) + " sets " + setting.group(1)
                                + " to a value; use an environment variable like ${RAZORPAY_KEY_SECRET}");
                    }
                }
            }
        }
        assertThat(problems).isEmpty();
    }

    @Test
    void theOptionalModulesStayOptionalAndThereIsNoJdbcDependency() throws IOException {
        String pom = Files.readString(root().resolve("qr-ivo-spring-boot-starter/pom.xml"));
        Matcher dependency = Pattern.compile("<dependency>(.*?)</dependency>", Pattern.DOTALL).matcher(pom);
        List<String> checked = new ArrayList<>();
        while (dependency.find()) {
            String block = dependency.group(1);
            boolean test = block.contains("<scope>test</scope>");
            boolean optional = block.contains("<optional>true</optional>");
            if (block.contains("<artifactId>qr-ivo-payments</artifactId>")
                    || block.contains("<artifactId>qr-ivo-razorpay</artifactId>")) {
                assertThat(optional).as(block).isTrue();
                checked.add(block);
            }
            if (block.matches("(?s).*<artifactId>(spring-jdbc|spring-boot-starter-jdbc|h2|wiremock-standalone|postgresql|mysql-connector-j|testcontainers-[a-z]+)</artifactId>.*")) {
                assertThat(test).as("only for tests: " + block).isTrue();
            }
        }
        assertThat(checked).hasSize(2);
    }

    @Test
    void theReadmeWarnsAboutTransactionalAndAsyncListeners() throws IOException {
        String readme = Files.readString(root().resolve("README.md"));
        assertThat(readme).contains("at least once").contains("plain `@EventListener`")
                .contains("`@TransactionalEventListener`").contains("`@Async`")
                .contains("QrIvoPaymentPaidEvent");
    }
}
