package com.example.myserver.config;

import com.example.myserver.service.FoodMasterCsvImporter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name = "food-master.import.enabled", havingValue = "true")
public class FoodMasterImportRunner implements ApplicationRunner {
    private static final Logger log = LoggerFactory.getLogger(FoodMasterImportRunner.class);
    private final FoodMasterCsvImporter importer;

    public FoodMasterImportRunner(FoodMasterCsvImporter importer) {
        this.importer = importer;
    }

    @Override
    public void run(ApplicationArguments args) {
        var result = importer.importResource(new ClassPathResource("data/food-master-v1.csv"));
        log.info(
                "FoodMaster import complete: dataset={}, parsed={}, inserted={}, stored={}",
                FoodMasterCsvImporter.SOURCE_DATASET,
                result.parsedRows(),
                result.insertedRows(),
                result.storedRows());
    }
}
