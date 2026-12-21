import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters

/** The slot that each test task takes: its size is the number of test JVMs that run at the same time. */
abstract class TestSlot : BuildService<BuildServiceParameters.None>
