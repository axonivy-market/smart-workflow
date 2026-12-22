package com.axonivy.utils.smart.workflow.model.spi.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Proxy;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.axonivy.utils.smart.workflow.guardrails.provider.DefaultGuardrailProvider;
import com.axonivy.utils.smart.workflow.guardrails.provider.GuardrailProvider;
import com.axonivy.utils.smart.workflow.model.dummy.DummyChatModelProvider;
import com.axonivy.utils.smart.workflow.model.spi.ChatModelProvider;
import com.axonivy.utils.smart.workflow.spi.internal.SpiLoader;

import ch.ivyteam.ivy.application.app.Application;
import ch.ivyteam.ivy.application.app.state.AppState;
import ch.ivyteam.ivy.application.project.Project;
import ch.ivyteam.ivy.environment.IvyTest;

@IvyTest
class TestSpiLoader {

  @Test
  void load() {
    var project = Project.current();
    var impls = new SpiLoader(project).load(ChatModelProvider.class);
    assertThat(impls).isNotEmpty();
    var dummies = impls.stream()
        .filter(p -> (p instanceof DummyChatModelProvider))
        .toList();
    assertThat(dummies)
        .as("SPI loader finds imlementors")
        .isNotEmpty();
  }

  @Test
  void load_noDuplicates_samePmvTwice() {
    var project = Project.current();
    var loader = new SpiLoader(project) {
      @Override
      protected Stream<Project> pmvsInScope() {
        return Stream.of(project, project);
      }
    };
    var impls = loader.load(ChatModelProvider.class);
    var classNames = impls.stream()
        .map(impl -> impl.getClass().getName())
        .toList();
    assertThat(classNames)
        .as("each provider class must appear only once even if the same PMV is in scope multiple times")
        .doesNotHaveDuplicates();
  }

  @Test
  void load_typeClassLoader_noPmvInScope() {
    var loader = new SpiLoader(Project.current()) {
      @Override
      protected Stream<Project> pmvsInScope() {
        return Stream.empty();
      }
    };
    var impls = loader.load(GuardrailProvider.class);
    assertThat(impls)
        .as("implementations visible to the class loader of the SPI type are found without any PMV in scope")
        .hasAtLeastOneElementOfType(DefaultGuardrailProvider.class);
  }

  @Test
  void load_typeClassLoader_inactiveApp() {
    var state = stub(AppState.class, "inactive", true);
    var app = stub(Application.class, "state", state);
    var project = stub(Project.class, "app", app);
    var impls = new SpiLoader(project).load(GuardrailProvider.class);
    assertThat(impls)
        .as("an inactive app has no runtime class loaders: no PMV is resolved")
        .hasAtLeastOneElementOfType(DefaultGuardrailProvider.class);
  }

  @SuppressWarnings("unchecked")
  private static <T> T stub(Class<T> type, String method, Object result) {
    return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, called, args) -> {
      if (called.getName().equals(method)) {
        return result;
      }
      throw new UnsupportedOperationException(called.getName());
    });
  }

}
