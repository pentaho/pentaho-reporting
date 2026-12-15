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

package org.pentaho.reporting.designer.core.settings;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import java.net.Authenticator;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.URI;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.Assert.assertEquals;

public class ProxySettingsTest {
  private Authenticator original;

  @Before
  public void setUp() {
    original = Authenticator.getDefault();
    new ProxySettings() {
      @Override
      public String getProxyUser() {
        return "proxy-user";
      }

      @Override
      public String getProxyPassword() {
        return "test-only";
      }
    }.installAuthenticator();
  }

  @After
  public void tearDown() {
    Authenticator.setDefault( original );
  }

  @Test
  public void expiredRepositorySessionIsNotRetriedWithProxyCredentials() throws Exception {
    AtomicInteger requests = new AtomicInteger();
    HttpServer server = HttpServer.create( new InetSocketAddress( "127.0.0.1", 0 ), 0 );
    server.createContext( "/", exchange -> {
      exchange.getResponseHeaders().add( "WWW-Authenticate", "Basic realm=\"pentaho\"" );
      exchange.sendResponseHeaders( requests.incrementAndGet() == 1 ? 401 : 403, -1 );
      exchange.close();
    } );
    server.start();
    try {
      URI uri = URI.create( "http://127.0.0.1:" + server.getAddress().getPort() );
      HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection( Proxy.NO_PROXY );
      connection.setRequestProperty( "Cookie", "JSESSIONID=expired" );
      connection.setRequestProperty( "Authorization", "Basic dXNlcjp0ZXN0" );
      int status = connection.getResponseCode();
      connection.disconnect();
      assertEquals( 1, requests.get() );
      assertEquals( 401, status );
    } finally {
      server.stop( 0 );
    }
  }

  @Test
  public void proxyChallengeStillReceivesCredentials() {
    assertEquals( "proxy-user", Authenticator.requestPasswordAuthentication(
      "proxy.example", null, 8080, "http", "proxy", "Basic", null, Authenticator.RequestorType.PROXY ).getUserName() );
  }
}
