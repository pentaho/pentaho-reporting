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

import org.pentaho.reporting.designer.core.settings.ProxySettings;
import org.pentaho.reporting.libraries.pensol.JCRSolutionFileModel;

import java.net.Authenticator;
import java.net.CookieHandler;
import java.net.CookieManager;
import java.net.HttpCookie;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.prefs.Preferences;

public final class PPP5051RealServerHarness {
  private static final String PREFERENCES_PATH =
    "org/pentaho/reporting/designer/core/settings/proxy-settings";
  private static final String PROXY_TYPE_KEY = "ProxyType";
  private static final String PROXY_USER_KEY = "ProxyUser";
  private static final String PROXY_PASSWORD_KEY = "ProxyPassword";

  private PPP5051RealServerHarness() {
  }

  public static void main( String[] args ) throws Exception {
    if ( args.length != 5 ) {
      System.err.println( "Usage: PPP5051RealServerHarness <base-url> <username> <password> <inject-stale|wait-timeout> <wait-seconds>" );
      System.exit( 2 );
    }

    String baseUrl = args[ 0 ];
    String username = args[ 1 ];
    String password = args[ 2 ];
    String mode = args[ 3 ].toLowerCase( Locale.ROOT );
    int waitSeconds = Integer.parseInt( args[ 4 ] );

    Authenticator originalAuthenticator = Authenticator.getDefault();
    CookieHandler originalCookieHandler = CookieHandler.getDefault();
    Preferences preferences = Preferences.userRoot().node( PREFERENCES_PATH );
    String originalProxyType = preferences.get( PROXY_TYPE_KEY, null );
    String originalProxyUser = preferences.get( PROXY_USER_KEY, null );
    String originalProxyPassword = preferences.get( PROXY_PASSWORD_KEY, null );
    int exitCode = 0;

    try {
      preferences.put( PROXY_TYPE_KEY, "NO_PROXY" );
      preferences.put( PROXY_USER_KEY, "ppp5051-invalid-proxy-user" );
      preferences.put( PROXY_PASSWORD_KEY, "ppp5051-test-only-password" );
      preferences.flush();

      ProxySettings.getInstance().installAuthenticator();
      JCRSolutionFileModel model = new JCRSolutionFileModel( baseUrl, username, password, 5000 );

      model.refresh();
      System.out.println( "INITIAL_REFRESH=SUCCESS" );
      System.out.flush();

      if ( "inject-stale".equals( mode ) ) {
        CookieHandler cookieHandler = CookieHandler.getDefault();
        if ( !(cookieHandler instanceof CookieManager) ) {
          System.out.println( "GLOBAL_COOKIE_MANAGER=UNCHANGED_OR_ABSENT" );
          System.out.println( "SECOND_REFRESH=UNVERIFIED" );
          exitCode = 20;
          returnWithCode( exitCode );
        }
        replaceSessionCookieWithExpiredCookie( (CookieManager) cookieHandler, URI.create( baseUrl ) );
        System.out.println( "STALE_COOKIE=INJECTED" );
      } else if ( "wait-timeout".equals( mode ) ) {
        System.out.println( "WAIT_SECONDS=" + waitSeconds );
        Thread.sleep( waitSeconds * 1000L );
      } else {
        throw new IllegalArgumentException( "Unknown mode: " + mode );
      }

      try {
        model.refresh();
        System.out.println( "SECOND_REFRESH=SUCCESS" );
        System.out.println( "RESULT=FIX_VERIFIED_AT_CLIENT" );
      } catch ( Exception expectedFailure ) {
        System.out.println( "SECOND_REFRESH=FAILED" );
        System.out.println( "EXCEPTION=" + exceptionChain( expectedFailure ) );
        System.out.println( "RESULT=ISSUE_REPRODUCED_AT_CLIENT" );
        exitCode = 10;
      }
    } catch ( HarnessExit exit ) {
      exitCode = exit.exitCode;
    } finally {
      restore( preferences, PROXY_TYPE_KEY, originalProxyType );
      restore( preferences, PROXY_USER_KEY, originalProxyUser );
      restore( preferences, PROXY_PASSWORD_KEY, originalProxyPassword );
      preferences.flush();
      Authenticator.setDefault( originalAuthenticator );
      CookieHandler.setDefault( originalCookieHandler );
    }
    System.exit( exitCode );
  }

  private static void returnWithCode( int exitCode ) {
    // The caller returns immediately so the finally block can restore JVM-global state.
    throw new HarnessExit( exitCode );
  }

  private static final class HarnessExit extends RuntimeException {
    private final int exitCode;

    HarnessExit( int exitCode ) {
      this.exitCode = exitCode;
    }
  }

  private static void replaceSessionCookieWithExpiredCookie( CookieManager cookieManager, URI baseUri ) {
    List<HttpCookie> existingCookies = new ArrayList<>( cookieManager.getCookieStore().getCookies() );
    for ( HttpCookie existingCookie : existingCookies ) {
      cookieManager.getCookieStore().remove( baseUri, existingCookie );
    }

    HttpCookie expiredCookie =
      new HttpCookie( "JSESSIONID", "PPP5051-EXPIRED-" + System.currentTimeMillis() );
    expiredCookie.setPath( "/" );
    expiredCookie.setVersion( 0 );
    cookieManager.getCookieStore().add( baseUri, expiredCookie );
  }

  private static void restore( Preferences preferences, String key, String value ) {
    if ( value == null ) {
      preferences.remove( key );
    } else {
      preferences.put( key, value );
    }
  }

  private static String exceptionChain( Throwable throwable ) {
    StringBuilder result = new StringBuilder();
    Throwable current = throwable;
    while ( current != null ) {
      if ( result.length() > 0 ) {
        result.append( " <- " );
      }
      result.append( current.getClass().getSimpleName() );
      if ( current.getMessage() != null && !current.getMessage().isEmpty() ) {
        result.append( ':' ).append( current.getMessage().replace( '\n', ' ' ).replace( '\r', ' ' ) );
      }
      current = current.getCause();
    }
    return result.toString();
  }
}
