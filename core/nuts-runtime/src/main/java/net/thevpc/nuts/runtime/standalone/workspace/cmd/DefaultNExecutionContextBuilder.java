/**
 * ====================================================================
 * Nuts : Network Updatable Things Service
 * (universal package manager)
 * <br>
 * is a new Open Source Package Manager to help install packages and libraries
 * for runtime execution. Nuts is the ultimate companion for maven (and other
 * build managers) as it helps installing all package dependencies at runtime.
 * Nuts is not tied to java and is a good choice to share shell scripts and
 * other 'things' . It's based on an extensible architecture to help supporting a
 * large range of sub managers / repositories.
 * <br>
 * <p>
 * Copyright [2020] [thevpc]  
 * Licensed under the GNU LESSER GENERAL PUBLIC LICENSE Version 3 (the "License"); 
 * you may  not use this file except in compliance with the License. You may obtain
 * a copy of the License at https://www.gnu.org/licenses/lgpl-3.0.en.html
 * Unless required by applicable law or agreed to in writing, software 
 * distributed under the License is distributed on an 
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, 
 * either express or implied. See the License for the specific language 
 * governing permissions and limitations under the License.
 * <br> ====================================================================
 */
package net.thevpc.nuts.runtime.standalone.workspace.cmd;

import net.thevpc.nuts.artifact.NArtifactCall;
import net.thevpc.nuts.artifact.NDefinition;
import net.thevpc.nuts.command.NExecutionContext;
import net.thevpc.nuts.command.NExecutionType;
import net.thevpc.nuts.core.NRunAs;
import net.thevpc.nuts.core.NSession;
import net.thevpc.nuts.io.NExecInput;
import net.thevpc.nuts.io.NExecOutput;
import net.thevpc.nuts.io.NPath;
import net.thevpc.nuts.time.NDuration;
import net.thevpc.nuts.collections.NCollections;

import java.util.*;

/**
 * Created by vpc on 1/15/17.
 */
public class DefaultNExecutionContextBuilder implements NExecutionContextBuilder {

    private NDefinition definition;
    private NSession session;
    private NDefinition runner;
    private Map<String, String> env;
    private List<String> executorOptions = new ArrayList<>();
    private List<String> workspaceOptions = new ArrayList<>();
    private List<String> arguments;
    private NArtifactCall executorDescriptor;
    private NPath cwd;
    private String commandName;
    private boolean failFast;
    private boolean detach;
    private boolean nohup;
    private boolean temporary;
    private NDuration sleepDuration = NDuration.ofSeconds(1);
    private NExecutionType executionType;
    private NRunAs runAs = NRunAs.currentUser();
    private NExecInput in;
    private NExecOutput out;
    private NExecOutput err;
    private boolean dry;
    private boolean bot;

    public DefaultNExecutionContextBuilder() {
    }

    public DefaultNExecutionContextBuilder(NDefinition definition,
                                           List<String> arguments, List<String> executorArgs, Map<String, String> env,
                                           NPath cwd, boolean failFast,
                                           boolean temporary,
                                           NExecutionType executionType,
                                           String commandName,
                                           NDuration sleepDuration,
                                           NExecInput in,
                                           NExecOutput out,
                                           NExecOutput err,
                                           boolean dry,
                                           boolean bot,
                                           NDefinition runner,
                                           NRunAs runAs,
                                           NSession session
    ) {
        this.commandName = commandName;
        this.definition = definition;
        this.arguments = NCollections.nonNullList(arguments);
        this.executorOptions = NCollections.nonNullList(executorArgs);
        this.sleepDuration = sleepDuration;
        this.cwd = cwd;
        if (env == null) {
            env = new LinkedHashMap<>();
        }
        this.env = env;
        this.failFast = failFast;
        this.temporary = temporary;
        this.executionType = executionType;
        this.executorDescriptor = definition.descriptor().executor();
        this.in = in;
        this.out = out;
        this.err = err;
        this.dry = dry;
        this.bot = bot;
        this.runner = runner;
        this.runAs = runAs;
        this.session = session;
    }

    public DefaultNExecutionContextBuilder(NExecutionContext other) {
        this.commandName = other.commandName();
        this.definition = other.definition();
        this.arguments = NCollections.nonNullList(other.arguments());
        this.executorOptions.addAll(NCollections.nonNullList(other.executorOptions()));
        this.cwd = other.directory();
        this.env = other.env();
        this.failFast = other.isFailFast();
        this.detach = other.isDetach();
        this.nohup = other.isNohup();
        this.temporary = other.isTemporary();
        this.executionType = other.executionType();
        this.executorDescriptor = other.executorDescriptor();
        this.sleepDuration = other.sleepDuration();
        this.in = other.in();
        this.out = other.out();
        this.err = other.err();
        this.dry = other.isDry();
        this.bot = other.isBot();
        this.runner = other.runner();
        this.runAs = other.runAs();
        this.session = other.session();
    }

    @Override
    public NDefinition runner() {
        return runner;
    }

    @Override
    public NExecutionContextBuilder runner(NDefinition runner) {
        this.runner=runner;
        return this;
    }

    public boolean isDry() {
        return dry;
    }

    public NExecutionContextBuilder dry(boolean dry) {
        this.dry = dry;
        return this;
    }

    public boolean isBot() {
        return bot;
    }

    public NExecutionContextBuilder bot(boolean bot) {
        this.bot = bot;
        return this;
    }

    @Override
    public String commandName() {
        return commandName;
    }

    public NDuration sleepDuration() {
        return sleepDuration;
    }

    @Override
    public String[] executorOptions() {
        return executorOptions.toArray(new String[0]);
    }

    @Override
    public NDefinition definition() {
        return definition;
    }

    @Override
    public List<String> arguments() {
        return arguments;
    }

    @Override
    public NArtifactCall executorDescriptor() {
        return executorDescriptor;
    }

    @Override
    public Map<String, String> env() {
        return env;
    }

    @Override
    public NPath directory() {
        return cwd;
    }

    public boolean isFailFast() {
        return failFast;
    }

    @Override
    public boolean isDetach() {
        return detach;
    }

    @Override
    public NExecutionContextBuilder detach(boolean detach) {
        this.detach = detach;
        return this;
    }

    @Override
    public boolean isNohup() {
        return nohup;
    }

    @Override
    public NExecutionContextBuilder nohup(boolean nohup) {
        this.nohup = nohup;
        return this;
    }

    @Override
    public boolean isTemporary() {
        return temporary;
    }

    @Override
    public NExecutionType executionType() {
        return executionType;
    }

    @Override
    public NRunAs runAs() {
        return runAs;
    }

    @Override
    public NExecutionContextBuilder definition(NDefinition definition) {
        this.definition = definition;
        return this;
    }

    public NExecutionContextBuilder sleepDuration(NDuration sleepMillis) {
        this.sleepDuration = sleepMillis;
        return this;
    }

    @Override
    public NExecutionContextBuilder env(Map<String, String> env) {
        this.env = env;
        return this;
    }

    @Override
    public NExecutionContextBuilder executorOptions(List<String> executorOptions) {
        this.executorOptions.clear();
        if (executorOptions != null) {
            this.executorOptions.addAll(NCollections.nonNullList(executorOptions));
        }
        return this;
    }

    @Override
    public NExecutionContextBuilder workspaceOptions(List<String> workspaceOptions) {
        this.workspaceOptions.clear();
        if (workspaceOptions != null) {
            this.workspaceOptions.addAll(NCollections.nonNullList(workspaceOptions));
        }
        return this;
    }

    @Override
    public NExecutionContextBuilder executorOptions(String[] executorOptions) {
        this.executorOptions.clear();
        if (executorOptions != null) {
            this.executorOptions.addAll(Arrays.asList(executorOptions));
        }
        return this;
    }

    @Override
    public NExecutionContextBuilder addExecutorOptions(List<String> executorOptions) {
        if (executorOptions != null) {
            this.executorOptions.addAll(executorOptions);
        }
        return this;
    }

    @Override
    public NExecutionContextBuilder addExecutorOptions(String[] executorOptions) {
        if (executorOptions != null) {
            this.executorOptions.addAll(Arrays.asList(executorOptions));
        }
        return this;
    }

    @Override
    public NExecutionContextBuilder arguments(String[] arguments) {
        this.arguments = NCollections.nonNullList(Arrays.asList(arguments));
        return this;
    }

    @Override
    public NExecutionContextBuilder executorDescriptor(NArtifactCall executorDescriptor) {
        this.executorDescriptor = executorDescriptor;
        return this;
    }

    @Override
    public NExecutionContextBuilder directory(NPath cwd) {
        this.cwd = cwd;
        return this;
    }

    @Override
    public NExecutionContextBuilder commandName(String commandName) {
        this.commandName = commandName;
        return this;
    }

    @Override
    public NExecutionContextBuilder failFast(boolean failFast) {
        this.failFast = failFast;
        return this;
    }

    @Override
    public NExecutionContextBuilder temporary(boolean temporary) {
        this.temporary = temporary;
        return this;
    }

    @Override
    public NExecutionContextBuilder temporary() {
        return temporary(true);
    }

    @Override
    public NExecutionContextBuilder executionType(NExecutionType executionType) {
        this.executionType = executionType;
        return this;
    }

    @Override
    public NExecutionContextBuilder session(NSession session) {
        this.session=session;
        return this;
    }

    @Override
    public NExecutionContextBuilder runAs(NRunAs runAs) {
        this.runAs = runAs == null ? NRunAs.currentUser() : runAs;
        return this;
    }

    @Override
    public NExecutionContext build() {
        return new DefaultNExecutionContext(
                definition, arguments, executorOptions, workspaceOptions, env, cwd,
                failFast, temporary, executionType,
                commandName, sleepDuration, in, out, err,dry,bot,runner,runAs, session
        ).detach(detach).nohup(nohup);
    }

    public NExecutionContextBuilder copyFrom(NExecutionContext other) {
        this.commandName = other.commandName();
        this.definition = other.definition();
        this.arguments = other.arguments();
        this.executorOptions.clear();
        this.executorOptions.addAll(other.executorOptions());
        this.workspaceOptions.clear();
        this.workspaceOptions.addAll(other.workspaceOptions());
        this.cwd = other.directory();
        this.env = other.env();
        this.failFast = other.isFailFast();
        this.detach = other.isDetach();
        this.nohup = other.isNohup();
        this.temporary = other.isTemporary();
        this.executionType = other.executionType();
        this.executorDescriptor = other.executorDescriptor();
        this.sleepDuration = other.sleepDuration();
        this.in = other.in();
        this.out = other.out();
        this.err = other.err();
        this.dry = other.isDry();
        this.runner = other.runner();
        this.runAs = other.runAs();
        this.session = other.session();
        return this;
    }

    public NExecInput getIn() {
        return in;
    }

    @Override
    public NExecutionContextBuilder in(NExecInput in) {
        this.in = in;
        return this;
    }

    public NExecOutput getOut() {
        return out;
    }

    @Override
    public NExecutionContextBuilder out(NExecOutput out) {
        this.out = out;
        return this;
    }

    public NExecOutput getErr() {
        return err;
    }

    @Override
    public NExecutionContextBuilder err(NExecOutput err) {
        this.err = err;
        return this;
    }
}
