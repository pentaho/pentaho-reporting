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

package org.pentaho.reporting.libraries.pensol;

import jakarta.ws.rs.core.HttpHeaders;
import jakarta.ws.rs.core.Configuration;
import jakarta.ws.rs.client.Client;
import org.glassfish.jersey.client.ClientRequest;
import org.glassfish.jersey.client.ClientResponse;
import org.glassfish.jersey.client.spi.AsyncConnectorCallback;
import org.glassfish.jersey.client.spi.Connector;
import org.glassfish.jersey.client.spi.ConnectorProvider;

import java.io.IOException;
import java.net.CookieManager;
import java.net.CookiePolicy;
import java.net.HttpCookie;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Future;

final class SessionAwareConnectorProvider implements ConnectorProvider {
  private final ConnectorProvider delegateProvider;

  SessionAwareConnectorProvider( ConnectorProvider delegateProvider ) {
    this.delegateProvider = delegateProvider;
  }

  @Override
  public Connector getConnector( Client client, Configuration configuration ) {
    return new SessionAwareConnector(
      delegateProvider.getConnector( client, configuration ),
      new CookieManager( null, CookiePolicy.ACCEPT_ALL ) );
  }

  private static final class SessionAwareConnector implements Connector {
    private final Connector delegate;
    private final CookieManager cookieManager;

    private SessionAwareConnector( Connector delegate, CookieManager cookieManager ) {
      this.delegate = delegate;
      this.cookieManager = cookieManager;
    }

    @Override
    public ClientResponse apply( ClientRequest request ) {
      ClientRequest retryRequest = new ClientRequest( request );
      boolean attachedCachedCookie = attachCookies( request );
      ClientResponse response = delegate.apply( request );
      storeCookies( response );

      if ( attachedCachedCookie && response.getStatus() == 401 ) {
        close( response );
        removeCookies( retryRequest.getUri() );
        retryRequest.getHeaders().remove( HttpHeaders.COOKIE );
        response = delegate.apply( retryRequest );
        storeCookies( response );
      }
      return response;
    }

    @Override
    public Future<?> apply( ClientRequest request, AsyncConnectorCallback callback ) {
      ClientRequest retryRequest = new ClientRequest( request );
      boolean attachedCachedCookie = attachCookies( request );
      AsyncConnectorCallback sessionCallback = new AsyncConnectorCallback() {
        private boolean retried;

        @Override
        public void response( ClientResponse response ) {
          storeCookies( response );
          if ( attachedCachedCookie && response.getStatus() == 401 && !retried ) {
            retried = true;
            close( response );
            removeCookies( retryRequest.getUri() );
            retryRequest.getHeaders().remove( HttpHeaders.COOKIE );
            delegate.apply( retryRequest, this );
            return;
          }
          callback.response( response );
        }

        @Override
        public void failure( Throwable failure ) {
          callback.failure( failure );
        }
      };
      return delegate.apply( request, sessionCallback );
    }

    @Override
    public String getName() {
      return "session-aware-" + delegate.getName();
    }

    @Override
    public void close() {
      cookieManager.getCookieStore().removeAll();
      delegate.close();
    }

    private boolean attachCookies( ClientRequest request ) {
      try {
        Map<String, List<String>> cookieHeaders =
          cookieManager.get( request.getUri(), request.getStringHeaders() );
        List<String> cookies = cookieHeaders.get( HttpHeaders.COOKIE );
        if ( cookies == null || cookies.isEmpty() ) {
          return false;
        }
        for ( String cookie : cookies ) {
          request.getHeaders().add( HttpHeaders.COOKIE, cookie );
        }
        return true;
      } catch ( IOException e ) {
        throw new IllegalStateException( "Unable to read session cookies for " + request.getUri(), e );
      }
    }

    private void storeCookies( ClientResponse response ) {
      try {
        cookieManager.put( response.getRequestContext().getUri(), response.getHeaders() );
      } catch ( IOException e ) {
        close( response );
        throw new IllegalStateException( "Unable to store session cookies from " + response.getRequestContext().getUri(), e );
      }
    }

    private void removeCookies( URI uri ) {
      List<HttpCookie> cookies = new ArrayList<>( cookieManager.getCookieStore().get( uri ) );
      cookies.forEach( cookie -> cookieManager.getCookieStore().remove( uri, cookie ) );
    }

    private static void close( ClientResponse response ) {
      response.close();
    }
  }
}
