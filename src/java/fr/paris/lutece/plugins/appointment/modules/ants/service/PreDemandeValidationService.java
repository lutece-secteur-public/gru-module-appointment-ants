/*
 * Copyright (c) 2002-2023, City of Paris
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions
 * are met:
 *
 *  1. Redistributions of source code must retain the above copyright notice
 *     and the following disclaimer.
 *
 *  2. Redistributions in binary form must reproduce the above copyright notice
 *     and the following disclaimer in the documentation and/or other materials
 *     provided with the distribution.
 *
 *  3. Neither the name of 'Mairie de Paris' nor 'Lutece' nor the names of its
 *     contributors may be used to endorse or promote products derived from
 *     this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS"
 * AND ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE
 * IMPLIED WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE
 * ARE DISCLAIMED. IN NO EVENT SHALL THE COPYRIGHT HOLDERS OR CONTRIBUTORS BE
 * LIABLE FOR ANY DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR
 * CONSEQUENTIAL DAMAGES (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF
 * SUBSTITUTE GOODS OR SERVICES; LOSS OF USE, DATA, OR PROFITS; OR BUSINESS
 * INTERRUPTION) HOWEVER CAUSED AND ON ANY THEORY OF LIABILITY, WHETHER IN
 * CONTRACT, STRICT LIABILITY, OR TORT (INCLUDING NEGLIGENCE OR OTHERWISE)
 * ARISING IN ANY WAY OUT OF THE USE OF THIS SOFTWARE, EVEN IF ADVISED OF THE
 * POSSIBILITY OF SUCH DAMAGE.
 *
 * License 1.0
 */

package fr.paris.lutece.plugins.appointment.modules.ants.service;

import java.io.IOException;
import fr.paris.lutece.util.httpaccess.InvalidResponseStatus;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Set;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.apache.commons.lang3.StringUtils;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import fr.paris.lutece.plugins.appointment.modules.ants.utils.HttpCallsUtils;
import fr.paris.lutece.plugins.appointment.modules.ants.web.PreDemandeStatusEnum;
import fr.paris.lutece.plugins.appointment.modules.ants.web.PredemandeResponse;
import fr.paris.lutece.portal.service.util.RepeatedErrorLog;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import fr.paris.lutece.portal.service.util.AppPropertiesService;
import fr.paris.lutece.util.httpaccess.HttpAccess;
import fr.paris.lutece.util.httpaccess.HttpAccessException;
import fr.paris.lutece.util.url.UrlItem;
import fr.paris.lutece.portal.service.datastore.DatastoreService;
import fr.paris.lutece.portal.service.html.EncodingService;

/**
 * This class provides methods for processing and validating predemande codes.
 */
public class PreDemandeValidationService
{
    private static final Logger LOGGER = LogManager.getLogger( );
    private static final RepeatedErrorLog API_ERRORS = new RepeatedErrorLog( LOGGER );
    private static final Set<String> API_ERROR_KEYS = ConcurrentHashMap.newKeySet( );
    private static final String KEY_ANSWER = "answer";
    private static final String KEY_REFUSED = "refused ";

    private static final String PROPERTY_ENDPOINT_STATUS = AppPropertiesService.getProperty( "ants.api.opt.get.status" );
    private static final String PROPERTY_API_OPT_AUTH_TOKEN_KEY = AppPropertiesService.getProperty( "ants.auth.token" );
    private static final String DATASTORE_KEY_AUTH_TOKEN = "module.appointment.ants.site_property.token";
    private static final String PROPERTY_ID_APPLICATION_PARAMETER = AppPropertiesService.getProperty( "ants.ids_application.parameters" );
    private static final String PROPERTY_MEETING_POINT_ID_PARAMETER = AppPropertiesService.getProperty( "ants.meeting_point_id.parameters" );
    private static final String PROPERTY_MEETING_POINT_ID_DEFAULT_VALUE = AppPropertiesService.getProperty( "ants.meeting_point_id.defaultValue" );

    // Timeout properties specific to the ANTS HTTP calls
    private static final String PROPERTY_SOCKET_TIMEOUT = "ants.api.socketTimeout";
    private static final String PROPERTY_CONNECTION_TIMEOUT = "ants.api.connectionTimeout";

    private PreDemandeValidationService( )
    {
    }

    /**
     * Processes a list of predemande codes to check their status and appointments.
     *
     * @param codes
     *            The list of predemande codes to process.
     * @return True if all predemande codes are validated and have appointments; otherwise, false.
     * @throws IOException
     *             If there is an error while processing the predemande codes.
     */
    public static boolean checkPredemandeCodesValidationAndAppointments( List<String> codes ) throws IOException
    {
        return areValidatedWithoutAppointment( getPreDemandeStatusAndAppointments( codes ), codes );
    }

    /**
     * Checks the answer of the ANTS status API: every code is known, validated and has no appointment yet.
     *
     * @param responseMap
     *            The answer of the API, by code
     * @param codes
     *            The predemande codes checked
     * @return True if every code is validated and has no appointment
     */
    static boolean areValidatedWithoutAppointment( Map<String, PredemandeResponse> responseMap, List<String> codes )
    {
        if ( responseMap.isEmpty( ) || !responseMap.keySet( ).containsAll( codes ) )
        {
            return false;
        }

        for ( PredemandeResponse predemande : responseMap.values( ) )
        {
            // an answer without the "appointments" key gives a null list: no appointment
            List<PredemandeResponse.Appointment> appointments = predemande.getAppointments( );

            if ( ( appointments != null && !appointments.isEmpty( ) ) || !PreDemandeStatusEnum.VALIDATED.name( ).equalsIgnoreCase( predemande.getStatus( ) ) )
            {
                return false;
            }
        }

        return true;
    }

    /**
     * Retrieves the pre-demande status and appointments from the API.
     *
     * @param codes
     *            The list of predemande codes to retrieve.
     * @return The JSON response from the API.
     * @throws IOException
     *             If there is an error while processing the predemande codes.
     */
    private static Map<String, PredemandeResponse> getPreDemandeStatusAndAppointments( List<String> codes ) throws IOException
    {
        UrlItem urlItem;
        String apiUrl = null;

        if ( !codes.isEmpty( ) )
        {
            urlItem = new UrlItem( PROPERTY_ENDPOINT_STATUS + PROPERTY_ID_APPLICATION_PARAMETER + "=" + codes.get( 0 ) );
            for ( int i = 1; i < codes.size( ); i++ )
            {
                urlItem.addParameter( PROPERTY_ID_APPLICATION_PARAMETER, codes.get( i ) );
            }
            // Add the "meeting_point_id" parameter and its value in the URL
            String strMeetingPointId = EncodingService.encodeUrl( PROPERTY_MEETING_POINT_ID_DEFAULT_VALUE ).replace( "+", "%20" );
            urlItem.addParameter( PROPERTY_MEETING_POINT_ID_PARAMETER, strMeetingPointId );

            apiUrl = urlItem.toString( );
        }

        // Create a new HttpAccess object with specific timeout values, if any was set,
        // otherwise the default configuration will be used
        HttpAccess httpAccess = HttpCallsUtils.getHttpAccessTimeoutFromProperties( PROPERTY_SOCKET_TIMEOUT, PROPERTY_CONNECTION_TIMEOUT );

        Map<String, String> headers = new HashMap<>( );
        headers.put( PROPERTY_API_OPT_AUTH_TOKEN_KEY, DatastoreService.getDataValue( DATASTORE_KEY_AUTH_TOKEN, StringUtils.EMPTY ) );

        try
        {
            String jsonResponse = httpAccess.doGet( apiUrl, null, null, headers );
            endApiErrors( );
            return parseStatusAnswer( jsonResponse, codes.size( ) );
        }
        catch( HttpAccessException ex )
        {
            logApiError( ex );
            return Collections.emptyMap( );
        }
    }

    /**
     * Writes a failure of the call once, then counts it: a visitor can cause it. The message of the exception is not written, it holds the URL, so the
     * codes of the users.
     *
     * @param e
     *            The failure
     */
    private static void logApiError( HttpAccessException e )
    {
        String strReason = e instanceof InvalidResponseStatus ? "status " + ( (InvalidResponseStatus) e ).getResponseStatus( ) : RepeatedErrorLog.describe( e );
        if ( isRequestRefused( e ) )
        {
            API_ERRORS.warnWithoutException( KEY_REFUSED + strReason, "The ANTS status API refused a request (" + strReason + "): the codes are refused", e );
            return;
        }
        API_ERROR_KEYS.add( strReason );
        API_ERRORS.errorWithoutException( strReason, "The ANTS status API cannot be called (" + strReason + "): the codes are refused", e );
    }

    /**
     * Tells a refusal of one request (4xx) from a failure of the service: no answer, 5xx, access refused, wrong address or too many calls
     *
     * @param e
     *            the failure
     * @return true if only this request is refused
     */
    private static boolean isRequestRefused( HttpAccessException e )
    {
        if ( !( e instanceof InvalidResponseStatus ) )
        {
            return false;
        }
        int nStatus = ( (InvalidResponseStatus) e ).getResponseStatus( );
        return nStatus >= 400 && nStatus < 500 && nStatus != 401 && nStatus != 403 && nStatus != 404 && nStatus != 405 && nStatus != 429;
    }

    /**
     * Ends the failures of the call: the API answers
     */
    private static void endApiErrors( )
    {
        long lCount = 0;

        for ( String strKey : API_ERROR_KEYS )
        {
            API_ERROR_KEYS.remove( strKey );
            lCount += API_ERRORS.end( strKey );
        }

        if ( lCount > 0 )
        {
            LOGGER.info( "The ANTS status API answers again after {} failure(s) on this instance", lCount );
        }
    }

    /**
     * Reads the answer of the ANTS status API. An answer that cannot be read is a failure of the remote service: one warning, without the codes of the
     * users (neither the URL, nor the message of the parser, which quotes the answer).
     *
     * @param strAnswer
     *            The answer of the API
     * @param nCodes
     *            The number of predemande codes asked
     * @return The answer by code, empty if it cannot be read
     */
    static Map<String, PredemandeResponse> parseStatusAnswer( String strAnswer, int nCodes )
    {
        String strReason = "no content";
        Exception cause = new IOException( strReason );

        if ( StringUtils.isNotBlank( strAnswer ) )
        {
            try
            {
                Map<String, PredemandeResponse> mapAnswer = new ObjectMapper( ).readValue( strAnswer, new TypeReference<HashMap<String, PredemandeResponse>>( )
                {
                } );

                if ( mapAnswer != null )
                {
                    API_ERRORS.end( KEY_ANSWER );
                    return mapAnswer;
                }
            }
            catch( JsonProcessingException ex )
            {
                strReason = ex.getClass( ).getSimpleName( );
                cause = ex;
            }
        }

        API_ERRORS.warnWithoutException( KEY_ANSWER, "The answer of the ANTS status API cannot be read (" + strReason + ", "
                + StringUtils.length( strAnswer ) + " characters, " + nCodes + " code(s) asked): the codes are refused", cause );

        return Collections.emptyMap( );
    }
}
