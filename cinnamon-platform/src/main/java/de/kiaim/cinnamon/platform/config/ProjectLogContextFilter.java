package de.kiaim.cinnamon.platform.config;

import de.kiaim.cinnamon.platform.model.entity.ProjectEntity;
import de.kiaim.cinnamon.platform.repository.ProjectRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * Filter for setting the project log context.
 * Uses the project ID contained in the request path, e.g. {@code /api/project/{projectId}/...}.
 * This also covers the callback requests of processes.
 *
 * @author Daniel Preciado-Marquez
 */
@Component
public class ProjectLogContextFilter extends OncePerRequestFilter {

	private static final String PROJECT_ID_KEY = "projectId";
	private static final String PROJECT_NAME_KEY = "projectName";

	private final ProjectRepository projectRepository;

	public ProjectLogContextFilter(final ProjectRepository projectRepository) {
		this.projectRepository = projectRepository;
	}

	@Override
	protected void doFilterInternal(final HttpServletRequest request,
	                                final HttpServletResponse response,
	                                final FilterChain chain) throws IOException, ServletException {
		setProjectLogContext(request);
		try {
			chain.doFilter(request, response);
		} finally {
			MDC.remove(PROJECT_ID_KEY);
			MDC.remove(PROJECT_NAME_KEY);
		}
	}

	private void setProjectLogContext(final HttpServletRequest request) {
		final UUID projectId = extractProjectIdFromUri(request.getRequestURI());
		if (projectId == null) {
			return;
		}

		projectRepository.findByExternalId(projectId).ifPresent(this::populateProjectContext);
	}

	@Nullable
	private UUID extractProjectIdFromUri(final String requestUri) {
		var parts = requestUri.split("/");

		for (int i = 0; i < parts.length; i++) {
			if (parts[i].equals("project") || parts[i].equals("workflow")) {
				if (i + 1 >= parts.length) {
					return null;
				}
				try {
					return UUID.fromString(parts[i + 1]);
				} catch (final IllegalArgumentException e) {
					return null;
				}
			}
		}

		return null;
	}

	private void populateProjectContext(final ProjectEntity project) {
		if (project.getId() != null) {
			MDC.put(PROJECT_ID_KEY, String.valueOf(project.getId()));
		}

		final var projectConfiguration = project.getProjectConfiguration();
		if (projectConfiguration != null && projectConfiguration.getProjectName() != null) {
			MDC.put(PROJECT_NAME_KEY, projectConfiguration.getProjectName());
		}
	}
}
