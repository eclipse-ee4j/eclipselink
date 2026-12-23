//
// Copyright (c) 2026 Contributors to the Eclipse Foundation. All rights reserved.
//
// This program and the accompanying materials are made available under the
// terms of the Eclipse Public License v. 2.0 which is available at
// http://www.eclipse.org/legal/epl-2.0,
// or the Eclipse Distribution License v. 1.0 which is available at
// http://www.eclipse.org/org/documents/edl-v10.php.
//
// SPDX-License-Identifier: EPL-2.0 OR BSD-3-Clause
//

// bundles/nightly: writes ResultSummary.dat with the number of tests and errors of every test report
// in nightlyTestReportsDir. A report that can't be parsed counts as one failed test.

import javax.xml.xpath.XPathConstants
import javax.xml.xpath.XPathFactory
import javax.xml.parsers.DocumentBuilderFactory

final NO_OF_TESTS_XPATH = "/html/body/div[@id='bodyColumn']/div[@id='contentBox']/section[2]/table/tr[2]/td[1]/text()"
final NO_OF_ERRORS_XPATH = "/html/body/div[@id='bodyColumn']/div[@id='contentBox']/section[2]/table/tr[2]/td[2]/text()"
final NO_OF_FAILURES_XPATH = "/html/body/div[@id='bodyColumn']/div[@id='contentBox']/section[2]/table/tr[2]/td[3]/text()"

final OUTPUT_FILE = "ResultSummary.dat"
// Like the old plugin's properties binding: placeholders of properties set during the build, such as
// specification.version from the root pom's validate phase, are resolved when the property is read
def prop
prop = { name ->
    def value = session.userProperties.getProperty(name, session.systemProperties.getProperty(name, project.properties.getProperty(name)))
    value?.replaceAll(/\$\{([^}]+)\}/) { all, key -> prop(key) ?: all }
}

def resultSummaryFile = new File(prop("nightlyTestReportsDir") + "/" + OUTPUT_FILE)
def reportDir = new File(prop("nightlyTestReportsDir"))

//Evaluate XPath and return result as integer
int processXml(String xml, String xpathQuery) {
    def xpath = XPathFactory.newInstance().newXPath()
    def dbf = DocumentBuilderFactory.newInstance()
    dbf.setValidating(false)
    dbf.setFeature("http://xml.org/sax/features/namespaces", false);
    dbf.setFeature("http://xml.org/sax/features/validation", false);
    dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-dtd-grammar", false);
    dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
    def builder = dbf.newDocumentBuilder()
    def inputStream = new ByteArrayInputStream(xml.bytes)
    def records = builder.parse(inputStream).documentElement
    def nodes = xpath.evaluate(xpathQuery, records, XPathConstants.NODESET)
    return nodes.item(0).getNodeValue().toInteger()
}

if (resultSummaryFile.exists()) {
    resultSummaryFile.delete()
}
File[] files = reportDir.listFiles()
for (File file : files) {
    if (file.isFile()) {
        try {
            noOfTests = processXml(file.text, NO_OF_TESTS_XPATH)
            noOfNewTests = noOfTests
            noOfErrors = processXml(file.text, NO_OF_ERRORS_XPATH) + processXml(file.text, NO_OF_FAILURES_XPATH)
        } catch (Exception e) {
            log.warn "Error cause: ${e}"
            log.warn "File: " + file.getName() + " can't be parsed. Result will be marked as a failed test!"
            noOfTests = 1
            noOfNewTests = 1
            noOfErrors = 1
        }
        resultSummaryFile.append file.
                getName() + ":" + noOfTests + ":" + noOfNewTests + ":" + noOfErrors + "\n"
    }
}
println resultSummaryFile.text
