/**
 * Future isolated compile/run adapter. The trusted worker owns the full test snapshot;
 * each sandbox receives only its own input. No host-JVM or host-shell execution belongs here.
 */
package cn.edu.smartcoding.runner.execution;
