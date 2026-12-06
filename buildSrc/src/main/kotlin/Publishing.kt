import org.gradle.api.Project
import org.gradle.api.artifacts.Configuration
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.AbstractPublishToMaven
import org.gradle.api.tasks.bundling.Jar
import org.gradle.plugins.signing.Sign
import org.gradle.plugins.signing.SigningExtension

private const val REPOSITORY_NAME = "verification" // publish tasks: publish*ToVerificationRepository
private const val SIGNING_KEY = "signingInMemoryKey"
private const val SIGNING_PASSWORD = "signingInMemoryKeyPassword"

// The metadata every POM carries. The repository does not exist yet: these
// are the planned addresses, and nothing in the build contacts them.
private const val REPOSITORY_URL = "https://github.com/alvaroq/nfc-document-reader"
private const val AUTHOR = "alvaroq"

/**
 * Publishing conventions of a published module, defined once for all of them:
 * POM metadata, a sources artifact, a documentation artifact generated from
 * the KDoc (Dokka), signing when a key is supplied, and a `verifyPublication`
 * task. Publications go to Maven local or to a directory inside `build/`:
 * nothing here knows a remote repository.
 *
 * The documentation module of the project must apply the Dokka plugin
 * (`alias(libs.plugins.dokka)`).
 */
fun Project.configurePublication(displayName: String, summary: String) {
    val publishing = extensions.getByType(PublishingExtension::class.java)
    val repo = rootProject.layout.buildDirectory.dir("verifyPublication/repo")
    val signingKey = providers.gradleProperty(SIGNING_KEY)
    val signed = signingKey.isPresent

    // Documentation: the Dokka HTML of the module, zipped as the javadoc artifact.
    val documentationJar = tasks.register("documentationJar", Jar::class.java) {
        group = "documentation"
        description = "Packs the API documentation generated from the KDoc."
        archiveClassifier.set("javadoc")
        from(tasks.named("dokkaGeneratePublicationHtml"))
    }

    publishing.repositories.maven {
        name = REPOSITORY_NAME
        url = uri(repo)
    }
    publishing.publications.withType(MavenPublication::class.java).configureEach {
        artifact(documentationJar)
        pom {
            name.set(displayName)
            description.set(summary)
            url.set(REPOSITORY_URL)
            licenses {
                license {
                    name.set("The Apache License, Version 2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                }
            }
            developers {
                developer {
                    id.set(AUTHOR)
                    name.set(AUTHOR)
                    url.set("https://github.com/$AUTHOR")
                }
            }
            scm {
                connection.set("scm:git:https://github.com/alvaroq/nfc-document-reader.git")
                developerConnection.set("scm:git:ssh://git@github.com/alvaroq/nfc-document-reader.git")
                url.set(REPOSITORY_URL)
            }
        }
    }

    // Signing: only with a key given through Gradle properties; never a file.
    pluginManager.apply("signing")
    extensions.getByType(SigningExtension::class.java).apply {
        if (signed) {
            useInMemoryPgpKeys(signingKey.get(), providers.gradleProperty(SIGNING_PASSWORD).orElse("").get())
            sign(publishing.publications)
        }
    }
    // Gradle does not see that publishing a signed file needs its signature task first.
    tasks.withType(AbstractPublishToMaven::class.java).configureEach {
        dependsOn(tasks.withType(Sign::class.java))
    }
    // A release (-Prelease=true) must not go out unsigned or as a snapshot.
    if (providers.gradleProperty("release").orNull == "true") {
        tasks.withType(AbstractPublishToMaven::class.java).configureEach { dependsOn(":checkReleaseReady") }
    }

    tasks.matching { it.name.endsWith("ToVerificationRepository") }.configureEach {
        mustRunAfter(":cleanVerificationRepository")
    }
    tasks.register("verifyPublication", VerifyPublication::class.java) {
        group = "verification"
        description = "Publishes $displayName to a directory in build/ and checks every expected file."
        repository.set(repo)
        signedExpected.set(signed)
        dependsOn(":cleanVerificationRepository", "publishAllPublicationsToVerificationRepository")
        // Kotlin Multiplatform creates its publications late: read them when the value is needed.
        expectedFiles.set(
            provider {
                publishing.publications.withType(MavenPublication::class.java).flatMap { publication ->
                    val base = publication.groupId.replace('.', '/') + "/" + publication.artifactId + "/" +
                        publication.version + "/" + publication.artifactId + "-" + publication.version
                    val artifacts = publication.artifacts.map { it.classifier to it.extension }.toSet() +
                        setOf("sources" to "jar", "javadoc" to "jar")
                    listOf("$base.pom", "$base.module") +
                        artifacts.map { (classifier, extension) ->
                            base + (classifier?.takeIf { it.isNotEmpty() }?.let { "-$it" } ?: "") + "." + extension
                        }
                }
            },
        )
    }
}
