package dev.finedata.ingestion.internal;

import dev.finedata.web.ApiFailure;
import java.util.UUID;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.builder.JobBuilder;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.batch.infrastructure.support.transaction.ResourcelessTransactionManager;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.event.EventListener;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.core.exception.SdkException;

@Configuration(proxyBeanMethods = false)
@EnableScheduling
class BatchExecution {
    @Bean
    Job ingestionBatch(JobRepository repository, Pipeline pipeline, JobStore jobs) {
        var export = new StepBuilder("extractProtectAndVerify", repository)
                .tasklet((contribution, context) -> {
                    var execution = contribution.getStepExecution();
                    var id = UUID.fromString(execution.getJobParameters().getString("ingestion"));
                    try {
                        jobs.stageResult(id, pipeline.execute(id));
                    } catch (ApiFailure error) {
                        jobs.fail(id, error.getMessage());
                        throw new IllegalStateException("Job d’ingestion rejeté.");
                    } catch (SdkException error) {
                        jobs.fail(id, "RustFS a refusé l’opération ou ne répond pas. Vérifiez le service et les droits d’ingestion.");
                        throw new IllegalStateException("Opération de stockage en échec.");
                    } catch (RuntimeException error) {
                        jobs.fail(id, "Impossible de terminer l’export (" + error.getClass().getSimpleName() + ").");
                        throw new IllegalStateException("Job d’ingestion en échec.");
                    }
                    return RepeatStatus.FINISHED;
                }, new ResourcelessTransactionManager()).build();
        return new JobBuilder("ingestionBatch", repository).preventRestart().start(export).build();
    }

    @Component
    static class Queue {
        private final JobStore jobs;
        private final JobOperator operator;
        private final Job job;
        private volatile boolean ready;

        Queue(JobStore jobs, JobOperator operator, @Qualifier("ingestionBatch") Job job) {
            this.jobs = jobs;
            this.operator = operator;
            this.job = job;
        }

        @EventListener(ApplicationReadyEvent.class)
        void recover() {
            jobs.recoverInterrupted();
            ready = true;
        }

        @Scheduled(fixedDelay = 700)
        void poll() {
            if (!ready) return;
            var id = jobs.claim();
            if (id == null) return;
            try {
                var execution = operator.start(job, new JobParametersBuilder().addString("ingestion", id.toString())
                        .toJobParameters());
                if (execution.getStatus() == BatchStatus.COMPLETED) {
                    jobs.complete(id);
                } else {
                    jobs.fail(id, "L’exécution Spring Batch a échoué avant la publication.");
                }
            } catch (Exception error) {
                jobs.fail(id, "La persistance Spring Batch ou la publication a échoué.");
            }
        }
    }
}
