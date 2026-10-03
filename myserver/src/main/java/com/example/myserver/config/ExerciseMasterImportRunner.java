package com.example.myserver.config;

import com.example.myserver.service.ExerciseMasterCsvImporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "exercise-master.import.enabled", havingValue = "true")
public class ExerciseMasterImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(ExerciseMasterImportRunner.class);
    private final ExerciseMasterCsvImporter importer;

    public ExerciseMasterImportRunner(ExerciseMasterCsvImporter importer) {
        this.importer = importer;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = importer.importResource(new ClassPathResource("data/exercise-master-v1.csv"));
        log.info(
                "ExerciseMaster import complete: parsed={}, inserted={}, stored={}",
                result.parsedRows(),
                result.insertedRows(),
                result.storedRows());
    }
}
