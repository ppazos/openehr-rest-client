package com.cabolabs.openehr.rest.client

import com.cabolabs.openehr.rm_1_0_2.ehr.*
import com.cabolabs.openehr.rm_1_0_2.composition.Composition
import com.cabolabs.openehr.rm_1_0_2.demographic.*
import com.cabolabs.openehr.rm_1_0_2.common.change_control.Version
import com.cabolabs.openehr.dto_1_0_2.ehr.EhrDto
import com.cabolabs.openehr.dto_1_0_2.demographic.*

import com.cabolabs.openehr.rm_1_0_2.data_types.text.*
import com.cabolabs.openehr.rm_1_0_2.data_types.quantity.* // dv parsers
import com.cabolabs.openehr.rm_1_0_2.data_types.quantity.date_time.*
import com.cabolabs.openehr.rm_1_0_2.data_types.basic.*
import com.cabolabs.openehr.rm_1_0_2.data_types.encapsulated.*
import com.cabolabs.openehr.rm_1_0_2.data_types.uri.*

import com.cabolabs.openehr.rm_1_0_2.support.identification.*

import com.cabolabs.openehr.rm_1_0_2.common.archetyped.Locatable

import groovy.json.JsonSlurper
import groovy.json.JsonOutput
import groovy.util.logging.*

import com.cabolabs.openehr.formats.OpenEhrJsonParserQuick
import com.cabolabs.openehr.formats.OpenEhrJsonSerializer
import com.cabolabs.openehr.opt.model.OperationalTemplate
import com.cabolabs.openehr.opt.model.OperationalTemplateSummary
import com.cabolabs.openehr.opt.parser.OperationalTemplateParser
import com.cabolabs.openehr.opt.instance_generator.JsonInstanceCanonicalGenerator2
import java.util.Properties
import java.io.InputStream
import java.nio.charset.StandardCharsets
import net.pempek.unicode.UnicodeBOMInputStream

import com.cabolabs.openehr.rest.client.auth.Authentication

@groovy.util.logging.Slf4j
class OpenEhrRestClient {

   Authentication auth

   String  baseUrl // = 'http://192.168.1.110:8080/ehrbase/rest/openehr/v1'

   Map lastError = [:] // parsed JSON that contains an error response
   Map headers = [:] // extra request headers to use in the POST endpoints like committer

   Map lastResponseHeaders = [:]
   int lastResponseCode
   boolean lastConnectionProblem = false // true if the last request threw an exception instead of getting a result, in that case, the error returned will be JSON and can be parsed

   ContentTypeEnum accept
   PreferEnum      prefer

   // TODO: refactor to share common code

   OpenEhrRestClient (
      String baseUrl,
      Authentication auth,
      ContentTypeEnum accept = ContentTypeEnum.JSON,
      PreferEnum prefer      = PreferEnum.REPRESENTATION
   ) {
      this.baseUrl = baseUrl
      this.auth   = auth
      this.accept = accept
      this.prefer = prefer
   }

   int getLastResponseCode()
   {
      this.lastResponseCode
   }

   // value example: 'name="John Doe", external_ref.id="BC8132EA-8F4A-11E7-BB31-BE2E44B06B34", external_ref.namespace="demographic", external_ref.type="PERSON"'
   // see https://specifications.openehr.org/releases/ITS-REST/Release-1.0.2/overview.html#design-considerations-http-headers
   def setCommitterHeader(String value)
   {
      // TODO: add a header object so we can validate it's required contents,
      // with a string the user can set anything...
      this.headers["openEHR-AUDIT_DETAILS.committer"] = value
   }

   // value example: code_string="532"
   // see https://specifications.openehr.org/releases/ITS-REST/Release-1.0.2/overview.html#design-considerations-http-headers
   def setLifecycleStateHeader(String value)
   {
      this.headers["openEHR-VERSION.lifecycle_state"] = value
   }

   // value example: code_string="251"
   // see https://specifications.openehr.org/releases/ITS-REST/Release-1.0.2/overview.html#design-considerations-http-headers
   def setChangeTypeHeader(String value)
   {
      this.headers["openEHR-AUDIT_DETAILS.change_type"] = value
   }

   // value example: value="An updated composition contribution description"
   // see https://specifications.openehr.org/releases/ITS-REST/Release-1.0.2/overview.html#design-considerations-http-headers
   def setDescriptionHeader(String value)
   {
      this.headers["openEHR-AUDIT_DETAILS.description"] = value
   }

   HttpURLConnection createConnection(String path)
   {
      return new URL(this.baseUrl + path).openConnection()
   }


   // EHR

   /**
    * Creates a default EHR, no payload was provided and returns the full representation of the EHR created.
    * @return EHR created.
    */
   EhrDto createEhr()
   {
      //def req = new URL(this.baseUrl +"/ehr").openConnection()
      def req = createConnection('/ehr')

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])

      req.setRequestProperty("Prefer", this.prefer.toString())
      req.setRequestProperty("Accept", this.accept.toString())

      // Response will always be a json string
      String response_body = doRequest(req)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201)) // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // FIXME: the parsing should rely on the response Content-Type, not assuming it will be JSON.
      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }

   EhrDto createEhr(String ehr_id)
   {
      def req = new URL(this.baseUrl +"/ehr/"+ ehr_id).openConnection()

      req.setRequestMethod("PUT")
      req.setDoOutput(true)

      req.setRequestProperty("Prefer", this.prefer.toString())
      req.setRequestProperty("Accept", this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])

      // Response will always be a json string
      String response_body = doRequest(req)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201)) // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }

   /**
    * Creates an EHR ith the given EHR_STATUS
    */
   EhrDto createEhr(EhrStatus ehr_status)
   {
      def req = new URL(this.baseUrl +"/ehr").openConnection()

      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(ehr_status)

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      req.setRequestProperty("Content-Type", "application/json") // add to send a status
      req.setRequestProperty("Prefer",       this.prefer.toString())
      req.setRequestProperty("Accept",       this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])

      // req.getOutputStream().write(body.getBytes("UTF-8"))


      // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201))  // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }

   /**
    * Creates an EHR ith the given EHR_STATUS and ehr_id
    */
   EhrDto createEhr(EhrStatus ehr_status, String ehr_id)
   {
      def req = new URL(this.baseUrl +"/ehr/"+ ehr_id).openConnection()

      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(ehr_status)

      req.setRequestMethod("PUT")
      req.setDoOutput(true)

      req.setRequestProperty("Content-Type", "application/json") // add to send a status
      req.setRequestProperty("Prefer",       this.prefer.toString())
      req.setRequestProperty("Accept",       this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])

      // req.getOutputStream().write(body.getBytes("UTF-8"))

      // Response will always be a json string
      String response_body = doRequest(req, body)

      if (this.lastResponseCode.equals(201)) // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }

      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }

   EhrDto getEhr(String ehr_id)
   {
      def req = new URL(this.baseUrl +"/ehr/"+ ehr_id).openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // Response will always be a json string
      String response_body = doRequest(req)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }


   EhrDto getEhrForSubject(String subject_id, String subject_namespace = 'DEMOGRAPHIC')
   {
      Map parameters = [:]

      if (subject_id)        parameters['subject_id']        = subject_id
      if (subject_namespace) parameters['subject_namespace'] = subject_namespace

      def queryString = parameters.collect { k, v ->
         "${URLEncoder.encode(k.toString(), 'UTF-8')}=${URLEncoder.encode(v.toString(), 'UTF-8')}"
      }.join('&')

      def req = new URL(this.baseUrl +"/ehr?${queryString}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept", this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // Response will always be a json string
      String response_body = doRequest(req)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()
         def ehr = parser.parseEhrDto(response_body)
         return ehr
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }


   // COMPOSITION

   Composition createComposition(String ehr_id, Composition compo)
   {
      def req = new URL("${this.baseUrl}/ehr/${ehr_id}/composition").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type",  "application/json")
      req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // NOTE: JSON only requests for now
      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(compo)

      // req.getOutputStream().write(body.getBytes("UTF-8"))


      // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201)) // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def compo_out = parser.parseJson(response_body)
         return compo_out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   Composition getComposition(String ehr_id, String version_uid)
   {
      def req = new URL("${this.baseUrl}/ehr/${ehr_id}/composition/${version_uid}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // Response will always be a json string
      String response_body = doRequest(req)

      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()
         def compo_out = parser.parseJson(response_body)
         return compo_out
      }


      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   Version getCompositionVersion(String ehr_id, String object_id, String version_at_time, Map parameters = [:])
   {
      if (version_at_time)
      {
         parameters['version_at_time'] = version_at_time
      }

      def queryString = parameters.collect { k, v ->
         "${URLEncoder.encode(k.toString(), 'UTF-8')}=${URLEncoder.encode(v.toString(), 'UTF-8')}"
      }.join('&')
      def req = new URL("${this.baseUrl}/ehr/${ehr_id}/versioned_composition/${object_id}/version?${queryString}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // Response will always be a json string
      String response_body = doRequest(req)
      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()
         parser.setSchemaFlavorAPI()
         def version = parser.parseVersionJson(response_body)
         return version
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no version is returned if there is an error
   }

   /**
    * version_uid is the VERSION.uid of the object to be updated, in the format versioned_object_id::system_id::version
    */
   Composition updateComposition(String ehr_id, Composition compo, String version_uid)
   {
      def parts = version_uid.split('::')
      if (parts.size() < 3)
      {
         throw new Exception("Wrong format for version_uid")
      }
      def versioned_object_id = parts[0]

      def req = new URL("${this.baseUrl}/ehr/${ehr_id}/composition/${versioned_object_id}").openConnection()

      req.setRequestMethod("PUT")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type",  "application/json")
      req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())
      req.setRequestProperty("If-Match",      version_uid)

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // TODO: this is the same code as in POST composition
      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(compo)

      // req.getOutputStream().write(body.getBytes("UTF-8"))


      // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: the openEHR API responds 200 for updates
      // TODO: need to check for other 2xx codes and report a warning since it's not strictly compliant
      if (this.lastResponseCode.equals(200)) // return=representation
      {
         def parser = new OpenEhrJsonParserQuick()
         def compo_out = parser.parseJson(response_body)
         return compo_out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }


   // TEMPLATE

   // TODO: we need a way to serialize OperationalTemplate to XML in openEHR-OPT
   def uploadTemplate(String opt)
   {
      def req = new URL("${this.baseUrl}/definition/template/adl1.4").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: the upload template request will always be XML until we have a JSON schema for OPT
      req.setRequestProperty("Content-Type", "application/xml")
      req.setRequestProperty("Accept",       "application/xml") //this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // TODO: Need some AUDIT for uploading OPTs..

      // NOTE: getOutputStream() actually sends the request
      // https://github.com/frohoff/jdk8u-dev-jdk/blob/master/src/share/classes/sun/net/www/protocol/http/HttpURLConnection.java#L1281-L1292
      // req.getOutputStream().write(opt.getBytes("UTF-8"))


      // Response will always be a json string
      String response_body = doRequest(req, opt)

      // TODO: make configurable if it accepts a 409 Conflict as successful for this service
      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201)) // Created
      {
         return response_body
      }
      else if (this.lastResponseCode.equals(204)) // No Content
      {
         return opt // returns the same opt as the input
      }
      else if (this.lastResponseCode.equals(409)) // Conflict
      {
         // NOTE: this is more a warning than an error
         this.lastError = [type: 'ERROR', message: "Conflict: template already exists"]
      }
      else
      {
         // NOTE: we could parse the error but different CDRs might return whatever they want,
         //       though we could check try parsing JSON then XML then treat it as string.
         if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
         {
            def json_parser = new JsonSlurper()
            this.lastError = json_parser.parseText(response_body)
         }
         else
         {
            println "No json errors "+ response_body
         }
         //this.lastError = [error: req.getErrorStream()?.getText()]
      }

      return null // no object is returned if there is an error
   }

   List<OperationalTemplateSummary> getTemplates()
   {
      def req = new URL("${this.baseUrl}/definition/template/adl1.4").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept", this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // Response will be a jsono or xml string
      String response_body = doRequest(req)

      List result = []

      if (this.lastResponseCode.equals(200))
      {
         // NOTE: we don't have parsers for Template Summary yet
         if (this.accept == ContentTypeEnum.JSON)
         {
            def slurper = new JsonSlurper()
            def list = slurper.parseText(response_body)

            for (summary in list)
            {
               result << new OperationalTemplateSummary(
                  templateId:       summary.template_id,
                  concept:          summary.concept,
                  archetypeId:      summary.archetype_id,
                  createdTimestamp: summary.created_timestamp // TODO: fix cammel case on attribute
               )
            }
         }
         else
         {
            def list = new XmlSlurper().parseText(response_body)

            for (summary in list.map)
            {
               result << new OperationalTemplateSummary(
                  templateId:       summary.entry.find{it.@key=='template_id'}.text(),
                  concept:          summary.entry.find{it.@key=='concept'}.text(),
                  archetypeId:      summary.entry.find{it.@key=='archetype_id'}.text(),
                  createdTimestamp: summary.entry.find{it.@key=='created_timestamp'}.text() // TODO: fix cammel case on attribute
               )
            }
         }

         return result
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }

   OperationalTemplate getTemplate(String templateId)
   {
      def req = new URL("${this.baseUrl}/definition/template/adl1.4/${templateId}").openConnection()

      def old_accept = this.accept
      this.accept = ContentTypeEnum.XML

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept", this.accept.toString()) // TODO: XML only for now

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // Response will be a jsono or xml string
      String response_body = doRequest(req)

      this.accept = old_accept

      OperationalTemplate opt

      if (this.lastResponseCode.equals(200))
      {
         // NOTE: we don't have parsers for Template Summary yet
         // if (this.accept == ContentTypeEnum.JSON)
         // {
         //    //def slurper = new JsonSlurper()
         //    //def list = slurper.parseText(response_body)

         //    // TODO: parse JSON template
         // }
         // else
         // {
            def parser = new OperationalTemplateParser()
            opt = parser.parse(response_body)
         // }

         return opt
      }

      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no ehr is returned if there is an error
   }


   ActorDto createActor(ActorDto actor)
   {
      def req = new URL("${this.baseUrl}/demographic/actor").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type",  "application/json")
      req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // NOTE: JSON only requests for now
      def serializer = new OpenEhrJsonSerializer()

      // FIXME: serialize DTO!
      def body = serializer.serialize(actor)

      // req.getOutputStream().write(body.getBytes("UTF-8"))


      // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201))
      {
         def parser = new OpenEhrJsonParserQuick()
         parser.setSchemaFlavorAPI()

         def out = parser.parseActorDto(response_body) // NOTE: parseJson doesn't work with the ActorDto
         return out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   // TODO: might need to change the return type to locatable since depending on the resolve_refs header, it might return the PRDTO
   //       same with the other createXXX
   PartyRelationship createRelationship(PartyRelationship relationship)
   {
      def req = new URL("${this.baseUrl}/demographic/relationship").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type",  "application/json")
      req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // NOTE: JSON only requests for now
      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(relationship)

      // req.getOutputStream().write(body.getBytes("UTF-8"));


      // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201))
      {
         def parser = new OpenEhrJsonParserQuick()

         // TODO:
         // resolveRefs will try to parse the DTO in the data
         // if (parameters.resolveRefs)
         // {
         //    parser.setSchemaFlavorAPI()
         // }

         parser.setSchemaFlavorAPI()

         def out = parser.parseJson(response_body)
         return out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // Expects a JSON error
      // NOTE: if other 2xx code is returned, this will try to parse it as an error and is not, see note above
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   Role createRole(Role role, String performerObjectId)
   {
      def req = new URL("${this.baseUrl}/demographic/actor/${performerObjectId}/role").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type", "application/json")
      req.setRequestProperty("Prefer",       this.prefer.toString())
      req.setRequestProperty("Accept",       this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // NOTE: JSON only requests for now
      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(role)

      // req.getOutputStream().write(body.getBytes("UTF-8"))

       // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201))
      {
         def parser = new OpenEhrJsonParserQuick()
         parser.setSchemaFlavorAPI()

         def out = parser.parseJson(response_body)
         return out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   RoleDto createRole(RoleDto role, String performerObjectId)
   {
      def req = new URL("${this.baseUrl}/demographic/actor/${performerObjectId}/role").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type", "application/json")
      req.setRequestProperty("Prefer",       this.prefer.toString())
      req.setRequestProperty("Accept",       this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // required commiter header
      if (!this.headers["openEHR-AUDIT_DETAILS.committer"])
      {
         throw new Exception("Header openEHR-AUDIT_DETAILS.committer is required")
      }

      req.setRequestProperty("openEHR-AUDIT_DETAILS.committer", this.headers["openEHR-AUDIT_DETAILS.committer"])


      // NOTE: JSON only requests for now
      def serializer = new OpenEhrJsonSerializer()
      def body = serializer.serialize(role)

      // req.getOutputStream().write(body.getBytes("UTF-8"))

       // Response will always be a json string
      String response_body = doRequest(req, body)

      // NOTE: add support to detect other 2xx statuses with a warning that the spec requires 201, but it's not wrong to return 200
      if (this.lastResponseCode.equals(201))
      {
         def parser = new OpenEhrJsonParserQuick()
         parser.setSchemaFlavorAPI()

         def out = parser.parseJson(response_body)
         return out
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }


      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }


   /**
   updateEhrStatus
   getComposition at time

   updateActor

   updateRelationship
   getRelationship
   createDirectory
   updateDirectory
   getDirectory
   createContribution
   getContribution
   getVersionedComposition
   ...
   */

   /* ActorDto or Actor, depending on the resolveRefs parameter */
   Locatable getActor(String version_uid, Map parameters = [:])
   {
      def queryString = parameters.collect { k, v ->
         "${URLEncoder.encode(k.toString(), 'UTF-8')}=${URLEncoder.encode(v.toString(), 'UTF-8')}"
      }.join('&')

      def req = new URL("${this.baseUrl}/demographic/actor/${version_uid}?${queryString}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept", this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // Response will always be a json string
      String response_body = doRequest(req)

      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()

         // resolveRefs will try to parse the DTO in the data
         if (parameters.resolveRefs)
         {
            parser.setSchemaFlavorAPI()
         }

         def actor_out = parser.parseJson(response_body) //parser.parseActorDto(response_body) // NOTE: parseJson doesn't work with the ActorDto
         return actor_out
      }

      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }


   Version getActorVersion(String object_id, String version_at_time, Map parameters = [:])
   {
      if (version_at_time)
      {
         parameters['version_at_time'] = version_at_time
      }

      def queryString = parameters.collect { k, v ->
         "${URLEncoder.encode(k.toString(), 'UTF-8')}=${URLEncoder.encode(v.toString(), 'UTF-8')}"
      }.join('&')

      def req = new URL("${this.baseUrl}/demographic/versioned_actor/${object_id}/version?${queryString}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)
      req.setRequestProperty("Accept", this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      // Response will always be a json string
      String response_body = doRequest(req)

      if (this.lastResponseCode.equals(200))
      {
         def parser = new OpenEhrJsonParserQuick()

         // resolveRefs will try to parse the DTO in the data
         if (parameters.resolveRefs)
         {
            parser.setSchemaFlavorAPI()
         }

         def version = parser.parseVersionJson(response_body)
         return version
      }

      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no compo is returned if there is an error
   }

   // QUERY (tests)

   def importQuery(String json_query)
   {
      def req = new URL("${this.baseUrl}/query/import").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      // NOTE: JSON only requests for now
      req.setRequestProperty("Content-Type",  "application/json")
      req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req) 

      String response_body = doRequest(req, json_query)

      if (this.lastResponseCode.equals(201))
      {
         def json_parser = new JsonSlurper()
         return json_parser.parseText(response_body)
      }
      else if (this.lastResponseCode.equals(204)) // return=minimal
      {
         return null
      }

      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null // no compo is returned if there is an error
   }

   def getQuery(String query_uid)
   {
      // TODO
   }

   List listQueries()
   {
      def req = new URL("${this.baseUrl}/definition/query").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)

      // NOTE: JSON only for now
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      String response_body = doRequest(req)

      if (this.lastResponseCode.equals(200))
      {
         // def parser = new OpenEhrJsonParserQuick()
         // def compo_out = parser.parseJson(response_body)
         // return compo_out

         // TODO: we don't have a standard class for the query structure yet, so we return the JSON object directly
         def json_parser = new JsonSlurper()
         return json_parser.parseText(response_body)
      }


      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }


      return null // no compo is returned if there is an error
   }

   // Query result types: query_result_count, query_result_list and query_result_grouped (grouped by ehr_id)
   // if count key is in the result, it's a count query
   // if the resultType is composition, ehr_status or folder, it can be grouped by ehr_id or not, depending on the configuration of the server, if it's grouped by ehr_id, the result is a map, if not, the result is a list
   QueryResult executeQuery(String query_id, Map<String, String> parameters = [:])
   {
      // Build query string
      def queryString = parameters.collect { k, v ->
         "${URLEncoder.encode(k.toString(), 'UTF-8')}=${URLEncoder.encode(v.toString(), 'UTF-8')}"
      }.join('&')

      def req = new URL("${this.baseUrl}/query/${query_id}/execute?${queryString}").openConnection()

      req.setRequestMethod("GET")
      req.setDoOutput(true)

      // NOTE: JSON only for now
      req.setRequestProperty("Content-Type",  "application/json")
      // req.setRequestProperty("Prefer",        this.prefer.toString())
      req.setRequestProperty("Accept",        this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)


      // Response will always be a json string
      String response_body = doRequest(req)

      // retrieveData is a request parameter ("true" as a String when it comes from a Map<String, String>)
      boolean retrieveData = parameters.retrieveData?.toString()?.equalsIgnoreCase('true') ?: false

      return parseQueryResultResponse(response_body, retrieveData)
   }

   // Ad-hoc (transient) AQL query: sent and executed directly against the server,
   // without needing a query stored/registered there beforehand (see executeQuery).
   QueryResult executeAdhocQuery(String aql, Map query_parameters = [:], int max = 20, int offset = 0)
   {
      def payload = [
         q:                aql,
         fetch:            max,
         offset:           offset,
         query_parameters: query_parameters
      ]

      def body = JsonOutput.toJson(payload)

      def req = new URL("${this.baseUrl}/query/aql").openConnection()

      req.setRequestMethod("POST")
      req.setDoOutput(true)

      req.setRequestProperty("Content-Type", "application/json")
      req.setRequestProperty("Accept",       this.accept.toString())

      // makes the authenticaiton magic over the current request
      this.auth.apply(req)

      String response_body = doRequest(req, body)

      return parseQueryResultResponse(response_body, false)
   }

   // Shared response parsing for both stored (executeQuery) and ad-hoc (executeAdhocQuery) AQL execution.
   // retrieveData comes from the caller: it is the executeQuery() request parameter, so it can't be read here.
   private QueryResult parseQueryResultResponse(String response_body, boolean retrieveData)
   {
      if (this.lastResponseCode.equals(200))
      {
         def json_parser = new JsonSlurper()
         def response_json  = json_parser.parseText(response_body)


         if (response_json._type == 'query_result_count')
         {
            return new QueryResult(
               resultType: response_json._type,
               count: response_json.count,
               retrieveData: false
            )
         }
         else if (response_json._type == 'query_result_list')
         {
            def parsed_items = []

            if (retrieveData) // locatable results
            {
               def parser = new OpenEhrJsonParserQuick()
               parser.setSchemaFlavorAPI()

               response_json.result.each { item ->
                  parsed_items << new QueryResultItemLocatable(
                     ehrUid:      item.meta.ehr_uid,     // can be null
                     subjectId:   item.meta.subject_id,  // can be null
                     timeCreated: parseDate(item.meta.time_created),
                     locatable:   parser.parseJson(item.locatable)
                  )
               }
            }
            else // summary results
            {
               response_json.result.each { item ->
                  if (item.type == 'COMPOSITION')
                  {
                     item.startTime = parseDate(item.startTime)
                  }

                  item.timeCommitted = parseDate(item.timeCommitted)
                  item.timeCreated   = parseDate(item.timeCreated)

                  parsed_items << new QueryResultItemSummary(item)
               }
            }

            return new QueryResult(
               resultType:   response_json._type,
               result:       parsed_items,    //  FIXME: if retrieveData => This should be parsed to the locatable or summary object
               retrieveData: retrieveData,
               offset:       response_json.pagination?.offset ?: 0,
               max:          response_json.pagination?.max ?: 0
            )
         }
         else if (response_json._type == 'query_result_grouped')
         {
            def parsed_items = [:] // ehr_id -> list of items

            if (retrieveData)
            {
               response_json.result.each { ehr_id, items ->

                  def parsed_item_list = []
                  def parser = new OpenEhrJsonParserQuick()
                  parser.setSchemaFlavorAPI()

                  items.each { item ->
                     parsed_item_list << new QueryResultItemLocatable(
                        ehrUId:      item.meta.ehr_uid,
                        subjectId:   item.meta.subject_id,
                        timeCreated: parseDate(item.timeCreated),
                        locatable:   parser.parseJson(item)
                     )
                     //parsed_item_list << parser.parseJson(item)
                  }

                  //parsed_items[ehr_id] = parsed_item_list
               }
            }
            else
            {
               response_json.result.each { ehr_id, items ->

                  def parsed_item_list = []

                  items.each { item ->
                     if (item.type == 'COMPOSITION')
                     {
                        item.startTime = parseDate(item.startTime)
                     }

                     item.timeCommitted = parseDate(item.timeCommitted)
                     item.timeCreated   = parseDate(item.timeCreated)

                     parsed_item_list << new QueryResultItemSummary(item)
                  }

                  parsed_items[ehr_id] = parsed_item_list
               }
            }

            return new QueryResult(
               resultType:   response_json._type,
               result:       parsed_items,
               retrieveData: retrieveData,
               offset:       response_json.pagination?.offset ?: 0,
               max:          response_json.pagination?.max ?: 0
            )
         }
         else if (response_json._type == 'query_result_projections')
         {
            def parsed_item_list = []
            response_json.result.each { item ->

               def parsed_item_list_row = []
               item.projections.each { projection ->

                  def projection_type = projection._type
                  // A path can legitimately resolve to nothing (e.g. an optional field
                  // never set on that instance) — the server returns a typeless/null projection.
                  def dv = projection_type ? this."parse_${projection_type}"(projection) : null // TODO: parse functions in a different class

                  // println projection

                  parsed_item_list_row << new QueryResultProjection(
                     type:        projection_type,
                     archetypeId: projection.archetype_id,
                     path:        projection.path,
                     dataPath:    projection.data_path, // helps grouping individual nodes into RM subtrees
                     value:       dv
                  )
               }

               parsed_item_list << new QueryResultItemProjections(
                  projections: parsed_item_list_row,

                  // meta
                  type:          item.meta._type,
                  ownerUid:      item.meta.owner_uid,
                  ehrUid:        item.meta.ehr_uid,
                  subjectId:     item.meta.subject_id,
                  timeCommitted: parseDate(item.meta.time_committed)
               )
            }

            def parsedHeaders = []
            response_json.headers.each { header ->
               parsedHeaders << new QueryResultHeader(
                  archetypeId: header.archetype_id,
                  path:        header.path,
                  name:        header.name,
                  rmTypeName:  header.rmTypeName
               )
            }

            return new QueryResult(
               resultType:   response_json._type,
               result:       parsed_item_list,
               headers:      parsedHeaders,
               retrieveData: false, // should be false
               offset:       response_json.pagination?.offset ?: 0,
               max:          response_json.pagination?.max ?: 0
            )

         }
         else
         {
            throw new Exception("Unknown query result type: ${response_json._type}")
         }

         // def parser = new OpenEhrJsonParserQuick()
         // def locatable_out = parser.parseJson(response_body)
         // return locatable_out
      }

      
      // Expects a JSON error
      if (this.lastConnectionProblem || this.lastResponseHeaders['Content-Type']?.startsWith('application/json'))
      {
         def json_parser = new JsonSlurper()
         this.lastError = json_parser.parseText(response_body)
      }
      else
      {
         println "No json errors "+ response_body
      }

      return null
   }

   static String removeBOM(byte[] bytes)
   {
      def inputStream = new ByteArrayInputStream(bytes)
      def bomInputStream = new UnicodeBOMInputStream(inputStream)
      bomInputStream.skipBOM() // NOP if no BOM is detected
      def br = new BufferedReader(new InputStreamReader(bomInputStream))
      return br.text // http://docs.groovy-lang.org/latest/html/groovy-jdk/java/io/BufferedReader.html#getText()
   }


   // connection https://github.com/openjdk/jdk11u/blob/master/src/java.base/share/classes/sun/net/www/protocol/http/HttpURLConnection.java
   String doRequest(HttpURLConnection connection, String body = "")
   {
      String response_body
      def stream

      try
      {
         // reset last XXX
         this.lastResponseHeaders = [:]
         this.lastResponseCode = -1
         this.lastError = [:]
         this.lastConnectionProblem = false


         connection.setRequestProperty("Content-Length", body.size().toString())

         // the headers can only be read before connecting, they are needed if the request has to be repeated
         Map requestHeaders = connection.getRequestProperties()

         sendRequest(connection, body)


         // NOTE: If we do getResponseCode() here and the response is 4xx or 5xx, then the code below won't
         // throw an IOException! Though by looking at the OpenJDK code, it should always throw the exception
         // https://github.com/openjdk/jdk11u/blob/master/src/java.base/share/classes/sun/net/www/protocol/http/HttpURLConnection.java#L1944

         this.lastResponseCode = connection.getResponseCode()

         // the cached credentials might have expired: renew them and repeat the request, only once
         if (this.lastResponseCode == 401 && this.auth.refresh())
         {
            connection = copyConnection(connection, requestHeaders)
            sendRequest(connection, body)
            this.lastResponseCode = connection.getResponseCode()
         }

         // NOTE: internally getErrorStream() can return the input stream
         // https://github.com/openjdk/jdk11u/blob/master/src/java.base/share/classes/sun/net/www/protocol/http/HttpURLConnection.java#L2019
         stream = connection.getErrorStream() // 4xx, 5xx
         if (stream)
         {
            response_body = stream.getText()
         }
         else
         {
            // FIXME: don't do if the response is 204 No Content
            // this throws an exception if the response status code is not 2xx
            response_body = connection.getInputStream().getText()
         }

         // Response Headers
         // REF: https://specifications.openehr.org/releases/ITS-REST/latest/overview.html#tag/Requests_and_responses/HTTP-headers/ETag-and-Last-Modified

         // [Keep-Alive:[timeout=60], Transfer-Encoding:[chunked], null:[HTTP/1.1 201], ETag:[fabc2805-46ce-4bc0-9c2f-5659095a1046], Connection:[keep-alive], Set-Cookie:[JSESSIONID=55FD0A496C1EBAB5824DC62A19679F60; Path=/; HttpOnly], Vary:[Access-Control-Request-Headers, Access-Control-Request-Method, Origin], Date:[Sat, 24 Aug 2024 20:20:29 GMT]]

         // Map<String, List<String>>
         Map responseHeaders = connection.getHeaderFields() // alternative .getHeaderField(name): String

         lastResponseHeaders['ETag'] = responseHeaders['ETag'] ? responseHeaders['ETag'][0] : null // NOTE: depending on the server, this chould be null
         lastResponseHeaders['Last-Modified'] = responseHeaders['Last-Modified'] ?: null // NOTE: this could also be null
         // TODO: also add Location for POST that creates resources

         if (responseHeaders['Content-Type'])
         {
            lastResponseHeaders['Content-Type'] = responseHeaders['Content-Type'][0] ?: null // application/json;charset=UTF-8
         }
      }
      catch (java.net.UnknownHostException e)
      {
         // Checked here because the message of the exception is just the URL and we need
         // a more explicit message.

         def message = JsonOutput.toJson(e.getMessage())[1..-2] // Remove first and last quote // escape

         response_body = """{
            \"type\": \"ERROR\",
            \"context\": \"This is an 'unknown host' error, check the host is correct\",
            \"message\": \"The host is unreachable: ${message}\"
         }"""

         this.lastConnectionProblem = true

         return response_body
      }
      // Parent exception for UnknownHostException, ConnectException and other network related exceptions
      // also when the response code is 5xx it throws IOException.
      // We shouldn't expect a response body when there is an exception, se we create one ourselves.
      catch (java.io.IOException e)
      {
         def message = JsonOutput.toJson(e.getMessage()) // escape

         response_body = """{
            \"type\": \"ERROR\",
            \"context\": \"This is a network related error, it's probable the connection couldn't be established\",
            \"message\": ${message}
         }"""

         this.lastConnectionProblem = true

         return response_body
      }
      catch (Exception e)
      {
         //println "Exception ------------------"+ e.getClass()
         //println e.getMessage()
         //e.printStackTrace()

         def message = JsonOutput.toJson(e.getMessage()) // escape

         e.printStackTrace()

         response_body = """{
            \"type\": \"ERROR\",
            \"context\": \"This is a generic error handler\",
            \"message\": ${message}
         }"""

         this.lastConnectionProblem = true

         return response_body
      }

      /*
      // Will have response code only if the connection was established
      if (this.lastResponseCode)
      {
         // Check the response body only if the server returned contents
         switch (this.lastResponseCode)
         {
            case 200..299:
               println this.lastResponseCode
            break
            case 400..499:
               println this.lastResponseCode
            break
            case 500..599:
               println this.lastResponseCode
               println response_body
            break
         }
      }
      */

      // Check if response body is a json , if not, create the json string
      // THIS IS AN EXTRA CHECK NOT REALLY NEEDED!
      if (response_body)
      {
         // println ">>> response body "+ response_body
         if (this.accept == ContentTypeEnum.JSON)
         {
            try
            {
               def json_parser = new JsonSlurper()
               json_parser.parseText(response_body)
            }
            catch(Exception e) // IllegalArgumentException or groovy.json.JsonException
            {
               def message = JsonOutput.toJson(response_body) // escape

               response_body = """{
                  \"type\": \"ERROR\",
                  \"context\": \"We got a response from the server but it's not in the expected format\",
                  \"message\": ${message}
               }"""

               this.lastConnectionProblem = true
               // This is not a connection problem, we got a result but it's not what's expected, but lets the client code to process the JSON as a response
            }
         }
         // TODO: XML
      }

      return response_body
   }

   private void sendRequest(HttpURLConnection connection, String body)
   {
      if (body)
      {
         connection.getOutputStream().write(body.getBytes("UTF-8"))
      }

      connection.connect()
   }

   // A connection can't be sent twice: creates a new one for the same request, with the current credentials
   private HttpURLConnection copyConnection(HttpURLConnection original, Map requestHeaders)
   {
      HttpURLConnection copy = original.getURL().openConnection()

      copy.setRequestMethod(original.getRequestMethod())
      copy.setDoOutput(original.getDoOutput())

      requestHeaders.each { name, values ->
         values.each { value -> copy.addRequestProperty(name, value) }
      }

      this.auth.apply(copy) // replaces the Authorization header

      return copy
   }

   /* FIXME: trucation should be an extension of the REST Client
   def truncateServer()
   {
      if (performDbTruncation) {
         def req = new URL(this.baseAdminUrl + "/truncate_all").openConnection()
         req.setRequestProperty("Authorization", "Bearer " + this.token)
         int code = req.getResponseCode()
         //req.getInputStream().getText()
      }
   }
   */

   private Date parseDate(String dateStr)
   {
      def tryFormats = [
         "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", // 2024-08-24T20:20:29.123Z or 2024-08-24T20:20:29.123+00:00
         "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", // 2024-08-24T20:20:29.123Z
         "yyyy-MM-dd'T'HH:mm:ssXXX",     // 2024-08-24T20:20:29Z or 2024-08-24T20:20:29+00:00
         "yyyy-MM-dd'T'HH:mm:ss'Z'"      // 2024-08-24T20:20:29Z
      ]

      for (fmt in tryFormats)
      {
         try
         {
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(fmt)
            if (fmt.endsWith("XXX"))
            {
               return sdf.parse(dateStr)
            }
            else
            {
               sdf.timeZone = TimeZone.getTimeZone("UTC")
               return sdf.parse(dateStr)
            }
         }
         catch (Exception e)
         {
            // try next
         }
      }

      // java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
      // sdf.timeZone = TimeZone.getTimeZone("UTC")
      // return sdf.parse(dateStr)
   }

   DvQuantity parse_DV_QUANTITY(Map dv)
   {
      new DvQuantity(magnitude: dv.magnitude, units: dv.units)
   }

   DvProportion parse_DV_PROPORTION(Map dv)
   {
      new DvProportion(numerator: dv.numerator, denominator: dv.denominator, type: dv.type)
   }

   DvCount parse_DV_COUNT(Map dv)
   {
      new DvCount(magnitude: dv.magnitude)
   }

   DvOrdinal parse_DV_ORDINAL(Map dv)
   {
      new DvOrdinal(
         value: dv.value,
         symbol: parse_DV_CODED_TEXT(dv.symbol)
      )
   }

   DvText parse_DV_TEXT(Map dv)
   {
      new DvText(value: dv.value)
   }

   DvCodedText parse_DV_CODED_TEXT(Map dv)
   {
      new DvCodedText(
         value: dv.value,
         defining_code: parse_CODE_PHRASE(dv.defining_code)
      )
   }

   CodePhrase parse_CODE_PHRASE(Map cp)
   {
      new CodePhrase(
         terminologyId: new TerminologyId(value: cp?.terminology_id?.value),
         codeString: cp?.code_string
      )
   }

   DvDateTime parse_DV_DATE_TIME(Map dv)
   {
      new DvDateTime(value: dv.value)
   }

   DvDate parse_DV_DATE(Map dv)
   {
      new DvDate(value: dv.value)
   }

   DvTime parse_DV_TIME(Map dv)
   {
      new DvTime(value: dv.value)
   }

   DvBoolean parse_DV_BOOLEAN(Map dv)
   {
      new DvBoolean(value: dv.value)
   }

   DvIdentifier parse_DV_IDENTIFIER(Map dv)
   {
      new DvIdentifier(
         issuer: dv.issuer,
         assigner: dv.assigner,
         id: dv.id,
         type: dv.type
      )
   }

   DvUri parse_DV_URI(Map dv)
   {
      new DvUri(value: dv.value)
   }

   DvEhrUri parse_DV_EHR_URI(Map dv)
   {
      new DvEhrUri(value: dv.value)
   }

   DvMultimedia parse_DV_MULTIMEDIA(Map dv)
   {
      new DvMultimedia(
         alternateText: dv.alternateText,
         uri: dv.uri,
         mediaType: parse_CODE_PHRASE(dv.mediaType),
         compressionAlgorithm: parse_CODE_PHRASE(dv.compressionAlgorithm),
         integrityCheckAlgorithm: parse_CODE_PHRASE(dv.integrityCheckAlgorithm),
         integrityCheck: dv.integrityCheck ? dv.integrityCheck.decodeBase64() : null,
         size: dv.size,
         width: dv.width,
         height: dv.height
      )
   }

   DvParsable parse_DV_PARSABLE(Map dv)
   {
      new DvParsable(
         value: dv.value,
         formalism: dv.formalism
      )
   }

   String parse_String(Map dv)
   {
      new String(dv.value)
   }


   // TODO: the rest of the DVs
   // DV_INTERVAL


}
