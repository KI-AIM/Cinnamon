package de.kiaim.cinnamon.test.platform.service;

import de.kiaim.cinnamon.platform.model.configuration.CinnamonConfiguration;
import de.kiaim.cinnamon.platform.model.entity.DataSetEntity;
import de.kiaim.cinnamon.platform.model.entity.PipelineEntity;
import de.kiaim.cinnamon.platform.model.entity.ProjectEntity;
import de.kiaim.cinnamon.platform.service.ReportPdfService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Tests the availability check of the report in {@link ReportPdfService}.
 * The report only requires a confirmed dataset, results of the pipeline are optional.
 *
 * @author Daniel Preciado-Marquez
 */
public class ReportPdfServiceTest {

	private CinnamonConfiguration cinnamonConfiguration;
	private ReportPdfService reportPdfService;

	@BeforeEach
	public void setUp() {
		cinnamonConfiguration = new CinnamonConfiguration();
		cinnamonConfiguration.getReportRenderer().setUrl("http://gotenberg:3000");
		cinnamonConfiguration.getReportRenderer().setPlatformUrl("http://platform:8080");
		reportPdfService = new ReportPdfService(cinnamonConfiguration, null, null);
	}

	@Test
	public void availableWithConfirmedDataset() {
		final ProjectEntity project = createProject(true, true);
		assertTrue(reportPdfService.isReportAvailable(project));
	}

	@Test
	public void notAvailableWithoutDataset() {
		final ProjectEntity project = new ProjectEntity(0);
		project.addPipeline(new PipelineEntity());
		assertFalse(reportPdfService.isReportAvailable(project));
	}

	@Test
	public void notAvailableWithUnconfirmedDataset() {
		final ProjectEntity project = createProject(false, true);
		assertFalse(reportPdfService.isReportAvailable(project));
	}

	@Test
	public void notAvailableWithoutPipeline() {
		final ProjectEntity project = createProject(true, false);
		assertFalse(reportPdfService.isReportAvailable(project));
	}

	@Test
	public void notAvailableWithoutRenderer() {
		cinnamonConfiguration.getReportRenderer().setUrl(null);
		final ProjectEntity project = createProject(true, true);
		assertFalse(reportPdfService.isReportAvailable(project));
	}

	private ProjectEntity createProject(final boolean confirmed, final boolean withPipeline) {
		final ProjectEntity project = new ProjectEntity(0);
		final DataSetEntity dataSet = new DataSetEntity(project.getOriginalData());
		dataSet.setConfirmedData(confirmed);
		project.getOriginalData().setDataSet(dataSet);
		if (withPipeline) {
			project.addPipeline(new PipelineEntity());
		}
		return project;
	}
}
