package io.github.mohammadm01.ismtimetables.bootspike;

import com.google.ortools.Loader;
import com.google.ortools.sat.CpModel;
import com.google.ortools.sat.CpSolver;
import com.google.ortools.sat.CpSolverStatus;
import com.google.ortools.sat.IntVar;
import com.google.ortools.sat.LinearExpr;
import org.springframework.boot.CommandLineRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * Minimal non-web Spring Boot executable JAR packaging spike.
 * No HTTP, no DB, no JPA, no security — tests native OR-Tools loading strictly.
 */
@SpringBootApplication
public class OrToolsBootSpikeApplication implements CommandLineRunner {

    public static void main(String[] args) {
        SpringApplication.run(OrToolsBootSpikeApplication.class, args);
    }

    @Override
    public void run(String... args) {
        System.out.printf("[BOOT-SPIKE] Java=%s (%s) OS=%s %s ClassLoader=%s%n",
            System.getProperty("java.version"),
            System.getProperty("java.vendor"),
            System.getProperty("os.name"),
            System.getProperty("os.arch"),
            OrToolsBootSpikeApplication.class.getClassLoader().getClass().getName());
        long t0 = System.nanoTime();
        Loader.loadNativeLibraries();
        double loadMs = (System.nanoTime() - t0) / 1_000_000.0;

        CpModel model = new CpModel();
        IntVar x = model.newIntVar(3, 10, "x");
        IntVar y = model.newIntVar(2, 10, "y");
        model.addEquality(LinearExpr.sum(new IntVar[]{x, y}), 10);
        model.maximize(x);

        CpSolver solver = new CpSolver();
        long t1 = System.nanoTime();
        CpSolverStatus status = solver.solve(model);
        double solveMs = (System.nanoTime() - t1) / 1_000_000.0;

        System.out.printf("[BOOT-SPIKE] nativeLoaded=true loadMs=%.2f status=%s x=%d y=%d solveMs=%.2f%n",
            loadMs, status.name(), solver.value(x), solver.value(y), solveMs);
        if (status != CpSolverStatus.OPTIMAL || solver.value(x) != 8 || solver.value(y) != 2) {
            throw new IllegalStateException("Unexpected Boot spike solve result: " + status);
        }
    }
}
