/*! ******************************************************************************
 *
 * Pentaho
 *
 * Copyright (C) 2026 by Pentaho Canada Inc. : http://www.pentaho.com
 *
 * Use of this software is governed by the Business Source License included
 * in the LICENSE.TXT file.
 *
 * Change Date: 2030-06-15
 ******************************************************************************/

package org.pentaho.reporting.designer.extensions.pentaho.repository;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.pentaho.reporting.designer.core.settings.ProxySettings;
import org.pentaho.reporting.designer.core.settings.ProxyType;
import org.pentaho.reporting.libraries.pensol.JCRSolutionFileModel;

import java.io.IOException;
import java.net.Authenticator;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;

public class SSOProxyIsolationTest {
  private static final String HTTP_NON_PROXY_HOSTS = "http.nonProxyHosts";
  private static final String PROXY_HOST = "proxy.example";

  private ProxySettings settings;
  private Authenticator originalAuthenticator;
  private ProxyType originalProxyType;
  private String originalProxyUser;
  private String originalProxyPassword;
  private String originalHttpProxyHost;
  private String originalHttpProxyPort;
  private String originalNonProxyHosts;

  @Before
  public void setUp() {
    settings = ProxySettings.getInstance();
    originalAuthenticator = Authenticator.getDefault();
    originalProxyType = settings.getProxyType();
    originalProxyUser = settings.getProxyUser();
    originalProxyPassword = settings.getProxyPassword();
    originalHttpProxyHost = System.getProperty( ProxySettings.HTTP_DOT_PROXY_HOST );
    originalHttpProxyPort = System.getProperty( ProxySettings.HTTP_DOT_PROXY_PORT );
    originalNonProxyHosts = System.getProperty( HTTP_NON_PROXY_HOSTS );

    settings.setProxyType( ProxyType.USER_PROXY );
    settings.setProxyUser( "proxy-user" );
    settings.setProxyPassword( "proxy-password" );
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, PROXY_HOST );
    System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, "8080" );
    System.setProperty( HTTP_NON_PROXY_HOSTS, "localhost|127.*" );
    settings.installAuthenticator();
  }

  @After
  public void tearDown() {
    Authenticator.setDefault( originalAuthenticator );
    settings.setProxyType( originalProxyType == null ? ProxyType.AUTO_DETECT_PROXY : originalProxyType );
    settings.setProxyUser( originalProxyUser );
    settings.setProxyPassword( originalProxyPassword );
    restoreProperty( ProxySettings.HTTP_DOT_PROXY_HOST, originalHttpProxyHost );
    restoreProperty( ProxySettings.HTTP_DOT_PROXY_PORT, originalHttpProxyPort );
    restoreProperty( HTTP_NON_PROXY_HOSTS, originalNonProxyHosts );
  }

  @Test
  public void expiredSsoSessionDoesNotUseProxyCredentialsAgainstOrigin() throws Exception {
    assertExpiredSessionRequestCount( PROXY_HOST, 8080 );
  }

  @Test
  public void expiredSsoSessionDoesNotUseProxyCredentialsWhenOriginAndProxyShareHost() throws Exception {
    AtomicInteger requestCount = new AtomicInteger();
    HttpServer server = HttpServer.create( new InetSocketAddress( "localhost", 0 ), 0 );
    server.createContext( "/", exchange -> rejectWithBasicChallenge( exchange, requestCount ) );
    server.start();

    try {
      int configuredProxyPort = server.getAddress().getPort() + 1;
      System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, "localhost" );
      System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, String.valueOf( configuredProxyPort ) );

      JCRSolutionFileModel model = new JCRSolutionFileModel(
        "http://localhost:" + server.getAddress().getPort(),
        "ignored-user",
        "ignored-password",
        5000,
        "EXPIRED-SSO-SESSION" );
      try {
        model.refresh();
        fail( "Expected the expired SSO session to fail once" );
      } catch ( Exception expected ) {
        assertFalse( expected.getMessage().contains( "proxy-user" ) );
      }

      assertEquals( 1, requestCount.get() );
    } finally {
      server.stop( 0 );
    }
  }

  private void assertExpiredSessionRequestCount( String proxyHost, int proxyPort ) throws Exception {
    AtomicInteger requestCount = new AtomicInteger();
    HttpServer server = HttpServer.create( new InetSocketAddress( "localhost", 0 ), 0 );
    server.createContext( "/", exchange -> rejectWithBasicChallenge( exchange, requestCount ) );
    server.start();

    try {
      System.setProperty( ProxySettings.HTTP_DOT_PROXY_HOST, proxyHost );
      System.setProperty( ProxySettings.HTTP_DOT_PROXY_PORT, String.valueOf( proxyPort ) );
      JCRSolutionFileModel model = new JCRSolutionFileModel(
        "http://localhost:" + server.getAddress().getPort(),
        "ignored-user",
        "ignored-password",
        5000,
        "EXPIRED-SSO-SESSION" );
      try {
        model.refresh();
        fail( "Expected the expired SSO session to fail once" );
      } catch ( Exception expected ) {
        assertFalse( expected.getMessage().contains( "proxy-user" ) );
      }
      assertEquals( 1, requestCount.get() );
    } finally {
      server.stop( 0 );
    }
  }

  private static void rejectWithBasicChallenge( HttpExchange exchange, AtomicInteger requestCount )
    throws IOException {
    requestCount.incrementAndGet();
    String authorization = exchange.getRequestHeaders().getFirst( "Authorization" );
    if ( authorization != null ) {
      exchange.getResponseHeaders().add( "X-Unexpected-Authorization", authorization );
    }
    exchange.getResponseHeaders().add( "WWW-Authenticate", "Basic realm=\"pentaho\"" );
    exchange.sendResponseHeaders( 401, -1 );
    exchange.close();
  }

  private static void restoreProperty( String key, String value ) {
    if ( value == null ) {
      System.clearProperty( key );
    } else {
      System.setProperty( key, value );
    }
  }
}
