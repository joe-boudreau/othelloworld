import org.gradle.api.DefaultTask
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.tasks.Classpath
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.options.Option
import org.gradle.process.ExecOperations
import javax.inject.Inject

abstract class BenchmarkTask : DefaultTask() {
    private var p1WeightsValue = ""
    private var p2WeightsValue = ""
    private var p1SearchDepthValue: Int? = null
    private var p2SearchDepthValue: Int? = null
    private var maxMoveTimeMillisValue: Long? = null
    private var p1EvaluatorVersionValue = "v3"
    private var p2EvaluatorVersionValue = "v3"
    private var p1AlgorithmValue = "negamax-alpha-beta"
    private var p2AlgorithmValue = "negamax-alpha-beta"
    private var p1WorkerImageValue = "othelloworld:benchmark"
    private var p2WorkerImageValue = "othelloworld:benchmark"
    private var workerCpuValue = 0
    private var workerCpusValue = 1
    private var workerMemoryMiBValue = 512


    @get:Inject
    abstract val execOperations: ExecOperations

    @get:Classpath
    abstract val runtimeClasspath: ConfigurableFileCollection

    @get:Input
    val p1Weights: String
        get() = p1WeightsValue

    @get:Input
    val p2Weights: String
        get() = p2WeightsValue

    @get:Input
    @get:Optional
    val p1SearchDepth: Int?
        get() = p1SearchDepthValue

    @get:Input
    @get:Optional
    val p2SearchDepth: Int?
        get() = p2SearchDepthValue

    @get:Input
    @get:Optional
    val maxMoveTimeMillis: Long?
        get() = maxMoveTimeMillisValue

    @get:Input
    val p1EvaluatorVersion: String
        get() = p1EvaluatorVersionValue

    @get:Input
    val p2EvaluatorVersion: String
        get() = p2EvaluatorVersionValue

    @get:Input
    val p1Algorithm: String
        get() = p1AlgorithmValue

    @get:Input
    val p2Algorithm: String
        get() = p2AlgorithmValue

    @get:Input
    val p1WorkerImage: String
        get() = p1WorkerImageValue

    @get:Input
    val p2WorkerImage: String
        get() = p2WorkerImageValue

    @get:Input
    val workerCpu: Int
        get() = workerCpuValue

    @get:Input
    val workerCpus: Int
        get() = workerCpusValue

    @get:Input
    val workerMemoryMiB: Int
        get() = workerMemoryMiBValue

    @Option(option = "p1-weights", description = "Path to player 1 weights file")
    fun setP1Weights(value: String) {
        p1WeightsValue = value
    }

    @Option(option = "p2-weights", description = "Path to player 2 weights file")
    fun setP2Weights(value: String) {
        p2WeightsValue = value
    }

    @Option(option = "p1-search-depth", description = "P1 search depth")
    fun setP1SearchDepth(value: String) {
        p1SearchDepthValue = value.toIntOrNull()
            ?: throw IllegalArgumentException("--p1-search-depth must be an integer")
    }

    @Option(option = "p2-search-depth", description = "P2 search depth")
    fun setP2SearchDepth(value: String) {
        p2SearchDepthValue = value.toIntOrNull()
            ?: throw IllegalArgumentException("--p2-search-depth must be an integer")
    }

    @Option(option = "max-move-time-ms", description = "Per-move search budget in milliseconds for both players (alpha-beta)")
    fun setMaxMoveTimeMillis(value: String) {
        maxMoveTimeMillisValue = value.toLongOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("--max-move-time-ms must be a positive integer")
    }

    @Option(option = "p1-evaluator-version", description = "P1 evaluator version")
    fun setP1EvaluatorVersion(value: String) {
        p1EvaluatorVersionValue = value
    }

    @Option(option = "p2-evaluator-version", description = "P2 evaluator version")
    fun setP2EvaluatorVersion(value: String) {
        p2EvaluatorVersionValue = value
    }

    @Option(option = "p1-algorithm", description = "Player 1 algorithm (default: negamax-alpha-beta)")
    fun setP1Algorithm(value: String) {
        p1AlgorithmValue = value
    }

    @Option(option = "p2-algorithm", description = "Player 2 algorithm (default: negamax-alpha-beta)")
    fun setP2Algorithm(value: String) {
        p2AlgorithmValue = value
    }

    @Option(option = "p1-worker-image", description = "Local Docker image for player 1 (default: othelloworld:benchmark)")
    fun setP1WorkerImage(value: String) {
        require(value.isNotBlank()) { "--p1-worker-image must be a local Docker image reference" }
        p1WorkerImageValue = value
    }

    @Option(option = "p2-worker-image", description = "Local Docker image for player 2 (default: othelloworld:benchmark)")
    fun setP2WorkerImage(value: String) {
        require(value.isNotBlank()) { "--p2-worker-image must be a local Docker image reference" }
        p2WorkerImageValue = value
    }

    @Option(option = "worker-cpu", description = "First logical CPU in the range shared by both workers (default: 0)")
    fun setWorkerCpu(value: String) {
        workerCpuValue = value.toIntOrNull()?.takeIf { it >= 0 }
            ?: throw IllegalArgumentException("--worker-cpu must be a non-negative integer")
    }

    @Option(option = "worker-cpus", description = "Number of logical CPUs available to each worker (default: 1)")
    fun setWorkerCpus(value: String) {
        workerCpusValue = value.toIntOrNull()?.takeIf { it > 0 }
            ?: throw IllegalArgumentException("--worker-cpus must be a positive integer")
    }

    @Option(option = "worker-memory-mib", description = "Memory cap per worker in MiB (default: 512)")
    fun setWorkerMemoryMiB(value: String) {
        workerMemoryMiBValue = value.toIntOrNull()?.takeIf { it >= 128 }
            ?: throw IllegalArgumentException("--worker-memory-mib must be at least 128")
    }

    @TaskAction
    fun runBenchmark() {

        require(p1EvaluatorVersion.isNotBlank()) { "Provide --p1-evaluator-version=<version>" }
        require(p2EvaluatorVersion.isNotBlank()) { "Provide --p2-evaluator-version=<version>" }
        require(p1Weights.isNotBlank()) { "Provide --p1-weights=<path>" }
        require(p2Weights.isNotBlank()) { "Provide --p2-weights=<path>" }

        execOperations.javaexec {
            classpath = runtimeClasspath
            mainClass.set("com.othelloworld.benchmark.BenchmarkMainKt")
            args(
                p1EvaluatorVersion,
                p2EvaluatorVersion,
                p1Weights,
                p2Weights,
                p1SearchDepth?.toString().orEmpty(),
                p2SearchDepth?.toString().orEmpty(),
                p1Algorithm,
                p2Algorithm,
                maxMoveTimeMillis?.toString().orEmpty(),
                workerCpu.toString(),
                workerMemoryMiB.toString(),
                p1WorkerImage,
                p2WorkerImage,
                workerCpus.toString(),
            )
        }
    }
}
