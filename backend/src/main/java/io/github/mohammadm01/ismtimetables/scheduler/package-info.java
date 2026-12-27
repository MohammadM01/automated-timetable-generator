/**
 * Isolated scheduling engine module.
 * Architecture rule: must remain free of Spring, JPA, Servlet, and HTTP dependencies
 * and must not depend on any other business module. Google OR-Tools CP-SAT will be
 * integrated here only in the authorized scheduling implementation phase.
 */
package io.github.mohammadm01.ismtimetables.scheduler;
