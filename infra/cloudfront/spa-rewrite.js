// CloudFront Function (runtime cloudfront-js-2.0), viewer-request, attached to the DEFAULT (S3) behavior ONLY.
//
// The frontend is a single-page app: /login or /some/deep/link has no object in S3 and must serve index.html so the
// router can take over. This is done here, per behavior, and NOT with distribution-wide custom error responses,
// because those would also rewrite API errors (a 404 or 401 from /api/*) into index.html with a 200.
function handler(event) {
  var request = event.request;
  var uri = request.uri;
  var lastSegment = uri.substring(uri.lastIndexOf('/') + 1);
  if (lastSegment.indexOf('.') === -1) {
    request.uri = '/index.html';
  }
  return request;
}
