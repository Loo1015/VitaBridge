import org.gradle.api.artifacts.dsl.RepositoryHandler
import org.gradle.api.artifacts.repositories.MavenArtifactRepository
import org.gradle.api.tasks.testing.Test

// CI-only init script: insert Google's official Maven Central GCS mirror ahead of
// repo.maven.apache.org so shared GitHub Actions runners do not fail with HTTP 429
// when fetching uncached Maven Central artifacts, while keeping Maven Central as fallback.
gradle.settingsEvaluated {
    fun insertGoogleMavenCentralMirror(repos: RepositoryHandler) {
        val centralIndex = repos.indexOfFirst {
            it is MavenArtifactRepository && it.url.toString().contains("repo.maven.apache.org")
        }
        if (centralIndex >= 0) {
            val mirror = repos.maven {
                name = "GoogleMavenCentralMirror"
                url = uri("https://maven-central.storage-download.googleapis.com/maven2/")
            }
            repos.remove(mirror)
            repos.add(centralIndex, mirror)
        }
    }
    insertGoogleMavenCentralMirror(pluginManagement.repositories)
    insertGoogleMavenCentralMirror(dependencyResolutionManagement.repositories)
}

gradle.allprojects {
    tasks.withType(Test::class.java).configureEach {
        systemProperty(
            "robolectric.dependency.repo.url",
            "https://maven-central.storage-download.googleapis.com/maven2"
        )
        systemProperty("robolectric.dependency.repo.id", "google-maven-central-mirror")
    }
}
